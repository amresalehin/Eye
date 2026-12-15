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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
    val engineId: String = BuffaloLFaceEngine.ENGINE_ID
)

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

/**
 * Modern, multi-engine face clustering and identity management store.
 *
 * Engines (production and experimental) operate with complete isolation:
 * - Engine-specific embeddings and model versions.
 * - Engine-partitioned face indexing status (indexing under one engine never causes another engine to skip a photo).
 * - Isolated clustering and people identities preventing experimental engines from corrupting production identities.
 * - Direct cross-engine comparison mechanism on shared photograph sets.
 */
class FaceClusterStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    private val appContext: Context = context.applicationContext

    private data class CachedSummariesEntry(
        val visiblePeople: List<PersonSummary>,
        val hiddenPeople: List<PersonSummary>,
        val allPeople: List<PersonSummary>,
        val version: Long
    )

    private data class CachedRawMediaIndexEntry(
        val byPersonUriCount: Map<String, Map<String, Int>>,
        val version: Long
    )

    private data class CachedMediaFacesEntry(
        val faces: List<DetectedMediaFace>,
        val version: Long
    )

    private data class CachedNamedPrototypesEntry(
        val prototypes: List<NamedPersonPrototype>,
        val version: Long
    )

    private data class CachedDuplicateSuggestionsEntry(
        val suggestions: List<DuplicatePersonSuggestion>,
        val version: Long
    )

    private data class AffectedClusterKey(
        val clusterId: String,
        val engineId: String,
        val modelVersion: String
    )

    private val summaryCacheByEngine = java.util.concurrent.ConcurrentHashMap<String, CachedSummariesEntry>()
    private val peopleScreenCacheByEngine = java.util.concurrent.ConcurrentHashMap<String, CachedPeopleScreenSnapshot>()
    private val rawMediaIndexCacheByEngine = java.util.concurrent.ConcurrentHashMap<String, CachedRawMediaIndexEntry>()
    private val mediaFacesCache = java.util.concurrent.ConcurrentHashMap<String, CachedMediaFacesEntry>()
    private val namedPrototypesCacheByEngine = java.util.concurrent.ConcurrentHashMap<String, CachedNamedPrototypesEntry>()
    private val duplicateSuggestionsCache = java.util.concurrent.ConcurrentHashMap<String, CachedDuplicateSuggestionsEntry>()
    private val coversEnsuredVersionByEngine = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun clearPeopleMemoryCache() {
        summaryCacheByEngine.clear()
        peopleScreenCacheByEngine.clear()
        rawMediaIndexCacheByEngine.clear()
        mediaFacesCache.clear()
        namedPrototypesCacheByEngine.clear()
        duplicateSuggestionsCache.clear()
        coversEnsuredVersionByEngine.clear()
    }

    fun getCachedVisiblePeople(engineId: String): List<PersonSummary>? {
        val entry = summaryCacheByEngine[engineId] ?: return null
        return if (entry.version == FaceStoreEvents.currentVersion()) entry.visiblePeople else null
    }

    fun isVisiblePeopleCacheFresh(engineId: String): Boolean {
        val entry = summaryCacheByEngine[engineId] ?: return false
        return entry.version == FaceStoreEvents.currentVersion()
    }

    private fun loadSummariesEntryCached(engineId: String): CachedSummariesEntry {
        val currentVersion = FaceStoreEvents.currentVersion()
        summaryCacheByEngine[engineId]?.takeIf { it.version == currentVersion }?.let { return it }
        val versionBefore = FaceStoreEvents.currentVersion()
        val all = personSummaries(includeHidden = true, engineId = engineId)
        val visible = all.filterNot { it.isHidden }
        val hidden = all.filter { it.isHidden }
        val entry = CachedSummariesEntry(
            visiblePeople = visible,
            hiddenPeople = hidden,
            allPeople = all,
            version = versionBefore
        )
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            summaryCacheByEngine[engineId] = entry
        }
        return entry
    }

    fun loadVisiblePeopleCached(engineId: String): List<PersonSummary> =
        loadSummariesEntryCached(engineId).visiblePeople

    fun loadAllPeopleCached(engineId: String): List<PersonSummary> =
        loadSummariesEntryCached(engineId).allPeople

    fun getCachedPeopleScreenSnapshot(engineId: String): CachedPeopleScreenSnapshot? {
        val entry = peopleScreenCacheByEngine[engineId] ?: return null
        return if (entry.version == FaceStoreEvents.currentVersion()) entry else null
    }

    fun isPeopleScreenSnapshotFresh(engineId: String, mediaSignature: Int): Boolean {
        val entry = peopleScreenCacheByEngine[engineId] ?: return false
        return entry.version == FaceStoreEvents.currentVersion() && entry.mediaSignature == mediaSignature
    }

    fun loadPeopleScreenSnapshotCached(
        engineId: String,
        availableUris: Collection<String>,
        mediaSignature: Int
    ): CachedPeopleScreenSnapshot {
        val currentVersion = FaceStoreEvents.currentVersion()
        peopleScreenCacheByEngine[engineId]?.takeIf {
            it.version == currentVersion && it.mediaSignature == mediaSignature
        }?.let { return it }

        val versionBefore = FaceStoreEvents.currentVersion()
        val summaries = loadSummariesEntryCached(engineId)
        val snapshot = CachedPeopleScreenSnapshot(
            people = summaries.visiblePeople,
            hiddenPeople = summaries.hiddenPeople,
            suggestions = getPendingSuggestions(engineId = engineId),
            mediaIndex = personMediaIndex(engineId, availableUris),
            mediaSignature = mediaSignature,
            version = versionBefore
        )
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            peopleScreenCacheByEngine[engineId] = snapshot
        }
        return snapshot
    }

    fun prewarmActivePeopleCache(context: Context) {
        runCatching {
            val activeEngine = FaceRecognitionSettings.getActiveEngine(context)
            if (activeEngine == FaceRecognitionSettings.ENGINE_DISABLED) return
            if (!isVisiblePeopleCacheFresh(activeEngine)) {
                loadVisiblePeopleCached(activeEngine)
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
        runCatching {
            db.rawQuery("PRAGMA busy_timeout = 15000", null).use { it.moveToFirst() }
            db.execSQL("PRAGMA synchronous = NORMAL")
            db.execSQL("PRAGMA temp_store = MEMORY")
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        FaceDbSchema.ensureIndexes(db)
    }

    override fun onCreate(db: SQLiteDatabase) {
        FaceDbSchema.createAll(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        FaceDbSchema.upgrade(db, oldVersion, newVersion)
    }

    // --- Face Bounds Lookup ---

    fun getFaceBounds(mediaUri: String, faceIndex: Int, engineId: String = BuffaloLFaceEngine.ENGINE_ID): RectF? {
        return readableDatabase.rawQuery(
            "SELECT box_left, box_top, box_right, box_bottom FROM faces WHERE media_uri=? AND face_index=? AND engine_id=? LIMIT 1",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val left = cursor.getFloat(0)
                val top = cursor.getFloat(1)
                val right = cursor.getFloat(2)
                val bottom = cursor.getFloat(3)
                if (right > left && bottom > top) RectF(left, top, right, bottom) else null
            } else null
        }
    }

    // --- Media Indexing Status Partitioned by Engine ---

    data class MediaIndexedInfo(
        val mediaUri: String,
        val engineId: String,
        val status: String,
        val faceCount: Int,
        val errorMessage: String?,
        val indexedAt: Long
    )

    data class EngineIndexingSnapshot(
        val indexedCount: Int,
        val mediaWithFacesCount: Int,
        val totalFacesCount: Int,
        val failedCount: Int,
        val failedMedia: List<Pair<String, String>>
    )

    /**
     * Computes indexed, with-faces, failed counts and failed-media list in a single chunked scan
     * of indexed_media + one faces count query, replacing 5 separate round-trips per engine.
     */
    fun getEngineIndexingSnapshot(
        mediaUris: List<String>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): EngineIndexingSnapshot {
        val totalFaces = indexedFaceCount(engineId)
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) {
            return EngineIndexingSnapshot(0, 0, totalFaces, 0, emptyList())
        }
        var indexed = 0
        var withFaces = 0
        var failed = 0
        val failedList = mutableListOf<Pair<String, String>>()
        for (batch in uniqueUris.chunked(800)) {
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            readableDatabase.rawQuery(
                "SELECT media_uri, status, face_count, error_message FROM indexed_media WHERE engine_id=? AND media_uri IN ($placeholders)",
                args
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val status = cursor.getString(1)
                    val faceCount = cursor.getInt(2)
                    val err = if (!cursor.isNull(3)) cursor.getString(3) else null
                    when (status) {
                        "done" -> {
                            indexed++
                            if (faceCount > 0) withFaces++
                        }
                        "failed" -> {
                            failed++
                            failedList.add(uri to (err ?: "Detection failed"))
                        }
                    }
                }
            }
        }
        return EngineIndexingSnapshot(
            indexedCount = indexed,
            mediaWithFacesCount = withFaces,
            totalFacesCount = totalFaces,
            failedCount = failed,
            failedMedia = failedList
        )
    }

    fun indexedMediaUriSet(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT media_uri FROM indexed_media WHERE engine_id=? AND status='done'",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out.add(c.getString(0)) }
        return out
    }

    fun isMediaIndexed(uri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Boolean =
        readableDatabase.rawQuery(
            "SELECT 1 FROM indexed_media WHERE media_uri=? AND engine_id=? AND status='done' LIMIT 1",
            arrayOf(uri, engineId)
        ).use { it.moveToFirst() }

    fun getMediaIndexedInfo(uri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID): MediaIndexedInfo? {
        return readableDatabase.rawQuery(
            "SELECT media_uri, engine_id, status, face_count, error_message, indexed_at FROM indexed_media WHERE media_uri=? AND engine_id=? LIMIT 1",
            arrayOf(uri, engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val errorCol = cursor.getColumnIndex("error_message")
                val err = if (errorCol >= 0 && !cursor.isNull(errorCol)) cursor.getString(errorCol) else null
                MediaIndexedInfo(
                    mediaUri = cursor.getString(0),
                    engineId = cursor.getString(1),
                    status = cursor.getString(2),
                    faceCount = cursor.getInt(3),
                    errorMessage = err,
                    indexedAt = cursor.getLong(5)
                )
            } else null
        }
    }

    @Synchronized
    fun clearMediaFaces(mediaUri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val affectedClusters = collectAffectedClustersForQuery(
                db = db,
                whereClause = "media_uri=? AND engine_id=? AND cluster_id IS NOT NULL",
                whereArgs = arrayOf(mediaUri, engineId)
            )
            db.delete("faces", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("indexed_media", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("review_suggestions", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("face_metrics_v2", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("pet_detections", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            db.delete("video_face_tracks", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            val clearCover = ContentValues().apply {
                putNull("cover_media_uri")
                putNull("cover_face_id")
                putNull("cover_face_index")
                put("updated_at", System.currentTimeMillis())
            }
            db.update("people", clearCover, "cover_media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            reconcileAfterFaceDeletion(db, affectedClusters, setOf(engineId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        runCatching { FaceThumbnailHelper.invalidate(mediaUri, appContext) }
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyMediaUpdated(mediaUri)
    }

    fun getFailedMedia(engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<Pair<String, String?>> {
        val list = mutableListOf<Pair<String, String?>>()
        readableDatabase.rawQuery(
            "SELECT media_uri, error_message FROM indexed_media WHERE engine_id=? AND status='failed'",
            arrayOf(engineId)
        ).use { cursor ->
            val errCol = cursor.getColumnIndex("error_message")
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                val err = if (errCol >= 0 && !cursor.isNull(errCol)) cursor.getString(errCol) else null
                list.add(uri to err)
            }
        }
        return list
    }

    /**
     * Returns failures scoped to the current media library, matching failedMediaCount(mediaUris, ...).
     */
    fun getFailedMedia(
        mediaUris: List<String>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<Pair<String, String?>> {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return emptyList()
        val list = mutableListOf<Pair<String, String?>>()
        for (batch in uniqueUris.chunked(800)) {
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            readableDatabase.rawQuery(
                "SELECT media_uri, error_message FROM indexed_media WHERE engine_id=? AND status='failed' AND media_uri IN ($placeholders)",
                args
            ).use { cursor ->
                val errorColumn = cursor.getColumnIndex("error_message")
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val error = if (errorColumn >= 0 && !cursor.isNull(errorColumn)) cursor.getString(errorColumn) else null
                    list.add(uri to error)
                }
            }
        }
        return list
    }

    @Synchronized
    fun markMediaFailed(uri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID, errorMessage: String? = null) {
        val values = ContentValues().apply {
            put("media_uri", uri)
            put("engine_id", engineId)
            put("indexed_at", System.currentTimeMillis())
            put("face_count", 0)
            put("status", "failed")
            if (errorMessage != null) {
                put("error_message", errorMessage)
            }
        }
        writableDatabase.insertWithOnConflict("indexed_media", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        FaceStoreEvents.notifyMediaUpdated(uri)
    }

    @Synchronized
    fun markMediaIndexed(
        uri: String,
        detectedFaces: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        captureTimeMillis: Long = 0L,
        latitude: Double? = null,
        longitude: Double? = null,
        isVideo: Boolean = false
    ) {
        val values = ContentValues().apply {
            put("media_uri", uri)
            put("engine_id", engineId)
            put("indexed_at", System.currentTimeMillis())
            put("face_count", detectedFaces)
            put("status", "done")
            putNull("error_message")
            put("capture_time_ms", captureTimeMillis)
            if (latitude != null && longitude != null && RecognitionContextScorer.isValidCoordinate(latitude, longitude)) {
                put("latitude", latitude)
                put("longitude", longitude)
            } else {
                putNull("latitude")
                putNull("longitude")
            }
            put("is_video", if (isVideo) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("indexed_media", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        FaceStoreEvents.notifyMediaUpdated(uri)
    }

    fun indexedMediaCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='done'",
            arrayOf(engineId)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun indexedMediaCount(mediaUris: List<String>, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return 0
        return uniqueUris.chunked(800).sumOf { batch ->
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='done' AND media_uri IN ($placeholders)",
                args
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }
    }

    fun mediaWithFacesCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='done' AND face_count > 0",
            arrayOf(engineId)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun mediaWithFacesCount(mediaUris: List<String>, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return 0
        return uniqueUris.chunked(800).sumOf { batch ->
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='done' AND face_count > 0 AND media_uri IN ($placeholders)",
                args
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }
    }

    fun indexedFaceCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM faces WHERE engine_id=?", arrayOf(engineId))
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun getMediaUrisWithFaces(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val result = mutableSetOf<String>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT DISTINCT media_uri FROM faces WHERE engine_id=?",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(cursor.getString(0))
                }
            }
            readableDatabase.rawQuery(
                "SELECT DISTINCT media_uri FROM indexed_media WHERE engine_id=? AND status='done' AND face_count > 0",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(cursor.getString(0))
                }
            }
        }
        return result
    }

    fun getFaceCountsByMediaUri(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Map<String, Int> {
        val counts = HashMap<String, Int>()
        runCatching {
            readableDatabase.rawQuery(
                "SELECT media_uri, face_count FROM indexed_media WHERE engine_id=? AND status='done' AND face_count >= 0",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    counts[cursor.getString(0)] = cursor.getInt(1)
                }
            }
            readableDatabase.rawQuery(
                "SELECT media_uri, COUNT(*) FROM faces WHERE engine_id=? GROUP BY media_uri",
                arrayOf(engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = cursor.getString(0)
                    val detected = cursor.getInt(1)
                    val existing = counts[uri] ?: 0
                    if (detected > existing) {
                        counts[uri] = detected
                    }
                }
            }
        }
        return counts
    }

    fun failedMediaCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='failed'",
            arrayOf(engineId)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun failedMediaCount(mediaUris: List<String>, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return 0
        return uniqueUris.chunked(800).sumOf { batch ->
            val placeholders = batch.joinToString(",") { "?" }
            val args = arrayOf(engineId, *batch.toTypedArray())
            readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM indexed_media WHERE engine_id=? AND status='failed' AND media_uri IN ($placeholders)",
                args
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }
    }

    fun clusterCount(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM clusters WHERE engine_id=?", arrayOf(engineId))
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }

    fun personCount(includeHidden: Boolean = false, engineId: String = BuffaloLFaceEngine.ENGINE_ID): Int {
        val clause = if (includeHidden) "WHERE engine_id=?" else "WHERE engine_id=? AND is_hidden = 0"
        return readableDatabase.rawQuery("SELECT COUNT(*) FROM people $clause", arrayOf(engineId))
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }

    // --- Face Ingestion & Clustering ---

    @Synchronized
    fun addFace(
        mediaUri: String,
        faceIndex: Int,
        rawEmbedding: FloatArray,
        maxDistance: Float = 0.60f,
        bounds: RectF? = null,
        confidence: Float = 1.0f,
        quality: Float = 1.0f,
        provenance: EmbeddingProvenance = EmbeddingProvenance.BUFFALO_L,
        qualityMetrics: FaceQualityMetrics? = null,
        mediaContext: MediaRecognitionContext? = null,
        replaceExisting: Boolean = false
    ): String {
        require(rawEmbedding.isNotEmpty()) { "Face embedding cannot be empty." }
        require(rawEmbedding.size == provenance.dimension) {
            "Embedding dimension mismatch: expected ${provenance.dimension}, got ${rawEmbedding.size}"
        }
        val embedding = normalize(rawEmbedding)
        val faceId = "${provenance.engineId}#${mediaUri}#${faceIndex}"
        val db = writableDatabase

        // 1. Check if observation already processed for this engine with current model version.
        // On forced same-model rescans (replaceExisting = true), overwrite the stored face with
        // fresh detection/embedding data and recompute its cluster centroid cleanly.
        var priorClusterId: String? = null
        var priorPersonId: String? = null
        var priorModelVersion: String? = null
        val existingRow = db.rawQuery(
            "SELECT cluster_id, person_id, model_version FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
            arrayOf(mediaUri, faceIndex.toString(), provenance.engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val cId = if (cursor.isNull(0)) null else cursor.getString(0)
                val pId = if (cursor.isNull(1)) null else cursor.getString(1)
                val mVer = if (cursor.isNull(2)) null else cursor.getString(2)
                Triple(cId, pId, mVer)
            } else null
        }
        val isReplacingExisting = existingRow != null
        if (existingRow != null) {
            val existingClusterId = existingRow.first
            priorClusterId = existingClusterId
            priorPersonId = existingRow.second
            priorModelVersion = existingRow.third
            if (!replaceExisting && priorModelVersion == provenance.modelVersion && !existingClusterId.isNullOrBlank()) {
                return existingClusterId
            }
            if (!existingClusterId.isNullOrBlank()) {
                var clusterValid = false
                var clusterPersonId: String? = null
                db.rawQuery(
                    """SELECT c.person_id FROM clusters c
                       INNER JOIN people p ON c.person_id = p.id
                       WHERE c.id=? AND c.person_id IS NOT NULL LIMIT 1""".trimIndent(),
                    arrayOf(existingClusterId)
                ).use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) {
                        clusterValid = true
                        clusterPersonId = c.getString(0)
                    }
                }
                if (!clusterValid) {
                    priorClusterId = null
                } else if (priorPersonId.isNullOrBlank()) {
                    priorPersonId = clusterPersonId
                }
            }
            if (!priorPersonId.isNullOrBlank()) {
                val personStillExists = db.rawQuery(
                    "SELECT 1 FROM people WHERE id=? LIMIT 1",
                    arrayOf(priorPersonId)
                ).use { it.moveToFirst() }
                if (!personStillExists) {
                    priorPersonId = null
                    priorClusterId = null
                }
            } else {
                priorClusterId = null
            }
        }

        // 2. Check user feedback exclusions for this face in this engine
        val excludedPersonIds = mutableSetOf<String>()
        db.rawQuery(
            """SELECT target_id FROM face_feedback
               WHERE source_id=? AND engine_id=? AND feedback_type IN ('REJECTED_MATCH', 'REMOVE_FACE_FROM_PERSON')""",
            arrayOf(faceId, provenance.engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                excludedPersonIds.add(cursor.getString(0))
            }
        }

        // 3. Search best candidate among compatible human clusters with recognition enabled.
        // Check same-media conflicts via a fast indexed lookup and lazily load per-person
        // temporal/location context ONLY for candidates inside the visual gate, avoiding
        // an O(N^2) full-table scan of faces on every addFace() call.
        val sameMediaPersonIds = if (mediaContext != null && !mediaContext.isVideo && mediaContext.mediaUri.isNotBlank()) {
            val ids = HashSet<String>()
            db.rawQuery(
                "SELECT DISTINCT person_id FROM faces WHERE media_uri=? AND engine_id=? AND person_id IS NOT NULL",
                arrayOf(mediaContext.mediaUri, provenance.engineId)
            ).use { c -> while (c.moveToNext()) c.getString(0)?.let { ids.add(it) } }
            ids
        } else {
            emptySet()
        }
        val visualCeiling = maxDistance + RecognitionContextScorer.MAX_VISUAL_SLACK
        val lazyCandidateContexts = HashMap<String, CandidateClusterContext?>()

        var bestClusterId: String? = null
        var bestPersonId: String? = null
        var bestDistance = Float.POSITIVE_INFINITY
        var secondBestDistance = Float.POSITIVE_INFINITY

        db.rawQuery(
            """SELECT c.id, c.centroid, c.person_id
               FROM clusters c
               INNER JOIN people p ON c.person_id = p.id
               WHERE c.engine_id=? AND c.model_version=? AND c.embedding_dim=?
                 AND c.person_id IS NOT NULL
                 AND COALESCE(p.allow_recognition, 1) = 1
                 AND COALESCE(p.entity_type, 'human') != 'pet'""",
            arrayOf(provenance.engineId, provenance.modelVersion, provenance.dimension.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val clusterId = cursor.getString(0)
                val centroid = bytesToFloats(cursor.getBlob(1))
                val personId = if (cursor.isNull(2)) null else cursor.getString(2)

                if (personId != null && personId in excludedPersonIds) continue
                if (personId != null && personId in sameMediaPersonIds) continue

                val rawDistance = cosineDistance(embedding, centroid)
                val eval = if (mediaContext != null && personId != null && rawDistance <= visualCeiling) {
                    val candCtx = lazyCandidateContexts.getOrPut(personId) {
                        loadCandidateClusterContextForPerson(db, provenance.engineId, personId)
                    }
                    RecognitionContextScorer.evaluate(
                        rawEmbeddingDistance = rawDistance,
                        maxDistance = maxDistance,
                        observationContext = mediaContext,
                        candidateContext = candCtx
                    )
                } else null

                if (eval != null && eval.sameMediaConflict) continue
                val distance = eval?.adjustedDistance ?: rawDistance

                if (distance < bestDistance) {
                    secondBestDistance = bestDistance
                    bestDistance = distance
                    bestClusterId = clusterId
                    bestPersonId = personId
                } else if (distance < secondBestDistance) {
                    secondBestDistance = distance
                }
            }
        }

        val effectiveThreshold = if (quality < 0.40f) maxDistance * 0.85f else maxDistance
        val isConfidentMatch = bestClusterId != null && bestDistance <= effectiveThreshold
        val isAmbiguous = isConfidentMatch && (secondBestDistance - bestDistance < 0.05f) && bestDistance > (effectiveThreshold * 0.8f)

        db.beginTransaction()
        try {
            val assignedClusterId: String
            val assignedPersonId: String

            if (priorClusterId != null && priorPersonId != null) {
                assignedClusterId = priorClusterId
                assignedPersonId = priorPersonId
            } else if (isConfidentMatch && !isAmbiguous && bestClusterId != null && bestPersonId != null) {
                assignedClusterId = bestClusterId
                assignedPersonId = bestPersonId
            } else {
                val newId = UUID.randomUUID().toString()
                assignedClusterId = newId
                assignedPersonId = newId

                val personValues = ContentValues().apply {
                    put("id", newId)
                    put("name", "")
                    put("cover_media_uri", mediaUri)
                    put("is_hidden", 0)
                    put("engine_id", provenance.engineId)
                    put("created_at", System.currentTimeMillis())
                    put("updated_at", System.currentTimeMillis())
                }
                db.insertOrThrow("people", null, personValues)

                val clusterValues = ContentValues().apply {
                    put("id", newId)
                    put("person_id", newId)
                    put("display_name", "")
                    put("centroid", floatsToBytes(embedding))
                    put("embedding_dim", provenance.dimension)
                    put("engine_id", provenance.engineId)
                    put("model_version", provenance.modelVersion)
                    put("face_count", 0)
                    put("representative_face_id", faceId)
                    put("created_at", System.currentTimeMillis())
                    put("updated_at", System.currentTimeMillis())
                }
                db.insertOrThrow("clusters", null, clusterValues)

                if (bestPersonId != null && bestDistance <= maxDistance * 1.15f) {
                    val suggestionValues = ContentValues().apply {
                        put("id", UUID.randomUUID().toString())
                        put("face_id", faceId)
                        put("media_uri", mediaUri)
                        put("face_index", faceIndex)
                        put("engine_id", provenance.engineId)
                        put("suggested_person_id", bestPersonId)
                        put("distance", bestDistance)
                        put("status", "pending")
                        put("created_at", System.currentTimeMillis())
                    }
                    db.insertWithOnConflict("review_suggestions", null, suggestionValues, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }

            val faceValues = ContentValues().apply {
                put("media_uri", mediaUri)
                put("face_index", faceIndex)
                put("engine_id", provenance.engineId)
                put("face_id", faceId)
                put("cluster_id", assignedClusterId)
                put("person_id", assignedPersonId)
                put("embedding", floatsToBytes(embedding))
                put("model_version", provenance.modelVersion)
                put("embedding_dim", provenance.dimension)
                put("format_version", provenance.formatVersion)
                put("box_left", bounds?.left ?: 0f)
                put("box_top", bounds?.top ?: 0f)
                put("box_right", bounds?.right ?: 0f)
                put("box_bottom", bounds?.bottom ?: 0f)
                put("detection_confidence", confidence)
                put("quality_score", quality)
                put("created_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("faces", null, faceValues, SQLiteDatabase.CONFLICT_REPLACE)

            val metrics = qualityMetrics ?: FaceQualityMetrics(
                blurScore = quality,
                poseScore = quality,
                sizeRatio = if (bounds != null) (bounds.width() * bounds.height()) / 1_000_000f else 0.05f,
                aspectRatio = if (bounds != null && bounds.height() > 0) bounds.width() / bounds.height() else 0.85f,
                overallQuality = quality
            )
            saveFaceMetrics(db, mediaUri, faceIndex, provenance.engineId, metrics)

            if (isReplacingExisting) {
                // Replacement overwrites an existing face row; recompute the exact mean centroid
                // and face_count rather than double-counting with updateCentroidIncremental.
                recomputeCentroid(db, assignedClusterId, provenance.engineId, provenance.modelVersion)
                val prevClusterId = priorClusterId
                if (!prevClusterId.isNullOrBlank() && prevClusterId != assignedClusterId) {
                    recomputeCentroid(
                        db,
                        prevClusterId,
                        provenance.engineId,
                        priorModelVersion?.takeIf { it.isNotBlank() } ?: provenance.modelVersion
                    )
                }
            } else {
                updateCentroidIncremental(db, assignedClusterId, embedding, provenance.engineId, provenance.modelVersion)
            }
            db.setTransactionSuccessful()
            return assignedClusterId
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Stores a raw detected face observation without immediately assigning a final cluster.
     * Used by modern incremental clustering pipelines.
     */
    @Synchronized
    fun addRawFaceObservation(
        mediaUri: String,
        faceIndex: Int,
        rawEmbedding: FloatArray,
        bounds: RectF? = null,
        confidence: Float = 1.0f,
        quality: Float = 1.0f,
        provenance: EmbeddingProvenance = EnteFaceConstants.PROVENANCE,
        qualityMetrics: FaceQualityMetrics? = null
    ) {
        require(rawEmbedding.isNotEmpty()) { "Face embedding cannot be empty." }
        require(rawEmbedding.size == provenance.dimension) {
            "Embedding dimension mismatch: expected ${provenance.dimension}, got ${rawEmbedding.size}"
        }
        val embedding = normalize(rawEmbedding)
        val faceId = "${provenance.engineId}#${mediaUri}#${faceIndex}"
        val db = writableDatabase

        db.beginTransaction()
        try {
            var existingClusterId: String? = null
            var existingPersonId: String? = null
            // Check if there was an existing face record with the same mediaUri and faceIndex
            db.rawQuery(
                "SELECT cluster_id, person_id FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), provenance.engineId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    existingClusterId = if (cursor.isNull(0)) null else cursor.getString(0)
                    existingPersonId = if (cursor.isNull(1)) null else cursor.getString(1)
                }
            }

            // If not found at same index, check if an existing face in this photo overlaps spatially (IoU >= 0.40)
            if (existingPersonId == null && bounds != null) {
                db.rawQuery(
                    "SELECT cluster_id, person_id, box_left, box_top, box_right, box_bottom FROM faces WHERE media_uri=? AND engine_id=? AND person_id IS NOT NULL",
                    arrayOf(mediaUri, provenance.engineId)
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val prevBounds = RectF(cursor.getFloat(2), cursor.getFloat(3), cursor.getFloat(4), cursor.getFloat(5))
                        if (calculateIoU(bounds, prevBounds) >= 0.40f) {
                            existingClusterId = cursor.getString(0)
                            existingPersonId = cursor.getString(1)
                            break
                        }
                    }
                }
            }

            val faceValues = ContentValues().apply {
                put("media_uri", mediaUri)
                put("face_index", faceIndex)
                put("engine_id", provenance.engineId)
                put("face_id", faceId)
                if (existingClusterId != null) put("cluster_id", existingClusterId) else putNull("cluster_id")
                if (existingPersonId != null) put("person_id", existingPersonId) else putNull("person_id")
                put("embedding", floatsToBytes(embedding))
                put("model_version", provenance.modelVersion)
                put("embedding_dim", provenance.dimension)
                put("format_version", provenance.formatVersion)
                put("box_left", bounds?.left ?: 0f)
                put("box_top", bounds?.top ?: 0f)
                put("box_right", bounds?.right ?: 0f)
                put("box_bottom", bounds?.bottom ?: 0f)
                put("detection_confidence", confidence)
                put("quality_score", quality)
                put("created_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("faces", null, faceValues, SQLiteDatabase.CONFLICT_REPLACE)

            val metrics = qualityMetrics ?: FaceQualityMetrics(
                blurScore = quality,
                poseScore = quality,
                sizeRatio = if (bounds != null) (bounds.width() * bounds.height()) / 1_000_000f else 0.05f,
                aspectRatio = if (bounds != null && bounds.height() > 0) bounds.width() / bounds.height() else 0.85f,
                overallQuality = quality
            )
            saveFaceMetrics(db, mediaUri, faceIndex, provenance.engineId, metrics)
            val groupingPending = ContentValues().apply {
                put("engine_id", provenance.engineId)
                put("model_version", provenance.modelVersion)
                put("strategy_version", -1)
                put("status", "pending")
                put("grouped_people", 0)
                put("face_count", -1)
                putNull("error_message")
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("grouping_state", null, groupingPending, SQLiteDatabase.CONFLICT_REPLACE)

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun saveFaceMetrics(
        mediaUri: String,
        faceIndex: Int,
        engineId: String,
        metrics: FaceQualityMetrics
    ) {
        saveFaceMetrics(writableDatabase, mediaUri, faceIndex, engineId, metrics)
    }

    private fun saveFaceMetrics(
        db: SQLiteDatabase,
        mediaUri: String,
        faceIndex: Int,
        engineId: String,
        metrics: FaceQualityMetrics
    ) {
        val vals = ContentValues().apply {
            put("media_uri", mediaUri)
            put("face_index", faceIndex)
            put("engine_id", engineId)
            put("blur_score", metrics.blurScore)
            put("pose_score", metrics.poseScore)
            put("size_ratio", metrics.sizeRatio)
            put("aspect_ratio", metrics.aspectRatio)
            put("overall_quality", metrics.overallQuality)
            put("version", metrics.version)
            put("created_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("face_metrics_v2", null, vals, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getFaceMetrics(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): FaceQualityMetrics? {
        return readableDatabase.rawQuery(
            """SELECT blur_score, pose_score, size_ratio, aspect_ratio, overall_quality, version
               FROM face_metrics_v2
               WHERE media_uri=? AND face_index=? AND engine_id=? LIMIT 1""",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                FaceQualityMetrics(
                    blurScore = cursor.getFloat(0),
                    poseScore = cursor.getFloat(1),
                    sizeRatio = cursor.getFloat(2),
                    aspectRatio = cursor.getFloat(3),
                    overallQuality = cursor.getFloat(4),
                    version = cursor.getInt(5)
                )
            } else null
        }
    }

    // --- People & Identity Management ---

    @Synchronized
    fun renamePerson(personId: String, name: String) {
        if (personId.isBlank()) return
        val cleanName = name.trim().take(80)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            var engineId = BuffaloLFaceEngine.ENGINE_ID
            var previousName = ""
            db.rawQuery("SELECT engine_id, name FROM people WHERE id=?", arrayOf(personId)).use {
                if (it.moveToFirst()) {
                    if (!it.isNull(0)) engineId = it.getString(0)
                    if (!it.isNull(1)) previousName = it.getString(1).orEmpty()
                }
            }

            val personVals = ContentValues().apply {
                put("name", cleanName)
                put("updated_at", now)
            }
            db.update("people", personVals, "id=?", arrayOf(personId))

            val clusterVals = ContentValues().apply {
                put("display_name", cleanName)
                put("updated_at", now)
            }
            db.update("clusters", clusterVals, "person_id=?", arrayOf(personId))

            recordFeedback(db, "RENAME_PERSON", personId, cleanName, engineId = engineId)
            if (previousName != cleanName) {
                val fromLabel = previousName.ifBlank { "Unnamed" }
                val toLabel = cleanName.ifBlank { "Unnamed" }
                recordCorrectionHistory(
                    db = db,
                    engineId = engineId,
                    actionType = CorrectionActionType.RENAME_PERSON,
                    summary = "Renamed $fromLabel to $toLabel",
                    payloadJson = CorrectionHistoryCodec.encodeRenamePayload(
                        RenameUndoPayload(personId = personId, previousName = previousName, newName = cleanName)
                    )
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    @Synchronized
    fun renameCluster(clusterId: String, name: String) {
        val personId = getPersonIdForCluster(clusterId) ?: clusterId
        renamePerson(personId, name)
    }

    @Synchronized
    fun mergePeople(sourcePersonId: String, targetPersonId: String): Boolean {
        if (sourcePersonId == targetPersonId) return false
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            val ok = mergePeopleInternal(db, sourcePersonId, targetPersonId, now)
            if (ok) db.setTransactionSuccessful()
            return ok
        } finally {
            db.endTransaction()
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    private fun mergePeopleInternal(
        db: SQLiteDatabase,
        sourcePersonId: String,
        targetPersonId: String,
        now: Long
    ): Boolean {
        if (sourcePersonId == targetPersonId) return false
        val sourceName = getPersonName(db, sourcePersonId)
        val targetName = getPersonName(db, targetPersonId)
        val finalName = if (targetName.isNotBlank()) targetName else sourceName

        var engineId = BuffaloLFaceEngine.ENGINE_ID
        db.rawQuery("SELECT engine_id FROM people WHERE id=?", arrayOf(targetPersonId)).use {
            if (it.moveToFirst() && !it.isNull(0)) engineId = it.getString(0)
        }

        val clusterVals = ContentValues().apply {
            put("person_id", targetPersonId)
            put("display_name", finalName)
            put("updated_at", now)
        }
        db.update("clusters", clusterVals, "person_id=?", arrayOf(sourcePersonId))

        val faceVals = ContentValues().apply {
            put("person_id", targetPersonId)
        }
        db.update("faces", faceVals, "person_id=?", arrayOf(sourcePersonId))

        // Migrate video_face_tracks and pet_detections before deleting source person (ON DELETE SET NULL).
        val refVals = ContentValues().apply {
            put("person_id", targetPersonId)
        }
        db.update("video_face_tracks", refVals, "person_id=?", arrayOf(sourcePersonId))
        db.update("pet_detections", refVals, "person_id=?", arrayOf(sourcePersonId))

        val targetVals = ContentValues().apply {
            put("name", finalName)
            put("updated_at", now)
        }
        db.update("people", targetVals, "id=?", arrayOf(targetPersonId))

        val remapFeedbackVals = ContentValues().apply {
            put("target_id", targetPersonId)
        }
        db.update(
            "face_feedback",
            remapFeedbackVals,
            "feedback_type='ASSIGN_FACE_TO_PERSON' AND target_id=? AND engine_id=?",
            arrayOf(sourcePersonId, engineId)
        )
        db.delete(
            "face_feedback",
            """engine_id=? AND target_id=? AND feedback_type IN ('REMOVE_FACE_FROM_PERSON', 'REJECTED_MATCH')
               AND source_id IN (
                   SELECT source_id FROM face_feedback
                   WHERE engine_id=? AND target_id=? AND feedback_type='ASSIGN_FACE_TO_PERSON'
               )""".trimIndent(),
            arrayOf(engineId, targetPersonId, engineId, targetPersonId)
        )
        db.delete(
            "face_feedback",
            "engine_id=? AND target_id=? AND feedback_type IN ('REMOVE_FACE_FROM_PERSON', 'REJECTED_MATCH')",
            arrayOf(engineId, sourcePersonId)
        )

        recordFeedback(db, "MERGE_PEOPLE", sourcePersonId, targetPersonId, engineId = engineId)
        db.delete("people", "id=?", arrayOf(sourcePersonId))
        db.delete("review_suggestions", "suggested_person_id=?", arrayOf(sourcePersonId))
        return true
    }

    @Synchronized
    fun splitCluster(clusterId: String, newPersonName: String = ""): String {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val newPersonId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()

            var engineId = BuffaloLFaceEngine.ENGINE_ID
            db.rawQuery("SELECT engine_id FROM clusters WHERE id=?", arrayOf(clusterId)).use {
                if (it.moveToFirst() && !it.isNull(0)) engineId = it.getString(0)
            }

            val personVals = ContentValues().apply {
                put("id", newPersonId)
                put("name", newPersonName.trim().take(80))
                put("is_hidden", 0)
                put("engine_id", engineId)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("people", null, personVals)

            val clusterVals = ContentValues().apply {
                put("person_id", newPersonId)
                put("display_name", newPersonName.trim().take(80))
                put("updated_at", now)
            }
            db.update("clusters", clusterVals, "id=?", arrayOf(clusterId))

            val faceVals = ContentValues().apply {
                put("person_id", newPersonId)
            }
            db.update("faces", faceVals, "cluster_id=?", arrayOf(clusterId))
            db.rawQuery(
                "SELECT media_uri, face_index FROM faces WHERE cluster_id=? AND engine_id=?",
                arrayOf(clusterId, engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    syncVideoFaceTrack(
                        db = db,
                        engineId = engineId,
                        mediaUri = cursor.getString(0),
                        faceIndex = cursor.getInt(1),
                        personId = newPersonId,
                        clusterId = clusterId
                    )
                }
            }

            recordFeedback(db, "SPLIT_CLUSTER", clusterId, newPersonId, engineId = engineId)
            db.setTransactionSuccessful()
            return newPersonId
        } finally {
            db.endTransaction()
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    @Synchronized
    fun removeFaceFromPerson(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            var oldClusterId: String? = null
            var oldPersonId: String? = null

            db.rawQuery(
                "SELECT cluster_id, person_id FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), engineId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    oldClusterId = cursor.getString(0)
                    oldPersonId = if (cursor.isNull(1)) null else cursor.getString(1)
                }
            }

            if (oldClusterId == null) return false

            val faceId = "${engineId}#${mediaUri}#${faceIndex}"
            val newClusterId = UUID.randomUUID().toString()
            val newPersonId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()

            val personVals = ContentValues().apply {
                put("id", newPersonId)
                put("name", "")
                put("cover_media_uri", mediaUri)
                put("is_hidden", 0)
                put("engine_id", engineId)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("people", null, personVals)

            var embBlob: ByteArray? = null
            var modelVersion = BuffaloLFaceEngine.MODEL_VERSION
            var dim = BuffaloLFaceEngine.EMBEDDING_DIMENSION
            db.rawQuery(
                "SELECT embedding, model_version, embedding_dim FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), engineId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    embBlob = cursor.getBlob(0)
                    modelVersion = cursor.getString(1).orEmpty()
                    dim = cursor.getInt(2)
                }
            }

            val clusterVals = ContentValues().apply {
                put("id", newClusterId)
                put("person_id", newPersonId)
                put("display_name", "")
                put("centroid", embBlob ?: ByteArray(0))
                put("embedding_dim", dim)
                put("engine_id", engineId)
                put("model_version", modelVersion)
                put("face_count", 1)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("clusters", null, clusterVals)

            val faceVals = ContentValues().apply {
                put("cluster_id", newClusterId)
                put("person_id", newPersonId)
            }
            db.update("faces", faceVals, "media_uri=? AND face_index=? AND engine_id=?", arrayOf(mediaUri, faceIndex.toString(), engineId))
            syncVideoFaceTrack(db, engineId, mediaUri, faceIndex, newPersonId, newClusterId)

            if (oldPersonId != null) {
                recordFeedback(db, "REMOVE_FACE_FROM_PERSON", faceId, oldPersonId, engineId = engineId)
            }
            if (oldClusterId != null) {
                recomputeCentroid(db, oldClusterId, engineId, modelVersion)
            }
            if (!oldPersonId.isNullOrBlank()) {
                val clearCover = ContentValues().apply {
                    putNull("cover_face_id")
                    putNull("cover_media_uri")
                    putNull("cover_face_index")
                    put("updated_at", now)
                }
                db.update(
                    "people",
                    clearCover,
                    "id=? AND (cover_face_id=? OR cover_media_uri=?)",
                    arrayOf(oldPersonId, faceId, mediaUri)
                )
            }
            pruneEmptyAutoPeople(db, engineId)

            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    /**
     * Merges multiple duplicate people into [targetPersonId]. Returns count of merged source people.
     */
    @Synchronized
    fun mergeMultiplePeople(
        sourcePersonIds: Collection<String>,
        targetPersonId: String
    ): Int {
        val sources = sourcePersonIds.distinct().filter { it != targetPersonId }
        if (sources.isEmpty()) return 0
        val db = writableDatabase
        val now = System.currentTimeMillis()
        var merged = 0
        db.beginTransaction()
        try {
            for (sourceId in sources) {
                if (mergePeopleInternal(db, sourceId, targetPersonId, now)) {
                    merged++
                }
            }
            if (merged > 0) db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
            if (merged > 0) {
                clearPeopleMemoryCache()
                FaceStoreEvents.notifyAllUpdated()
            }
        }
        return merged
    }

    /**
     * Manually assigns or reassigns a single face to an existing person.
     */
    @Synchronized
    fun assignFaceToPerson(
        mediaUri: String,
        faceIndex: Int,
        targetPersonId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Boolean = assignFacesToPerson(
        faces = listOf(mediaUri to faceIndex),
        targetPersonId = targetPersonId,
        engineId = engineId
    ) > 0

    /**
     * Manually assigns or reassigns a batch of faces to an existing person in one transaction.
     */
    @Synchronized
    fun assignFacesToPerson(
        faces: List<Pair<String, Int>>,
        targetPersonId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int {
        val uniqueFaces = faces.distinct()
        if (uniqueFaces.isEmpty() || targetPersonId.isBlank()) return 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            val targetName = getPersonName(db, targetPersonId)
            val now = System.currentTimeMillis()
            var targetClusterId: String? = null
            var targetModelVersion = BuffaloLFaceEngine.MODEL_VERSION

            db.rawQuery(
                "SELECT id, model_version FROM clusters WHERE person_id=? AND engine_id=? ORDER BY face_count DESC LIMIT 1",
                arrayOf(targetPersonId, engineId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    targetClusterId = cursor.getString(0)
                    targetModelVersion = cursor.getString(1).orEmpty().ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                }
            }

            val affectedOldClusters = LinkedHashMap<String, String>() // clusterId -> modelVersion
            val affectedOldPeople = LinkedHashSet<String>()
            val priorFaceSnapshots = mutableListOf<StoredFace>()
            var updatedCount = 0

            for ((mediaUri, faceIndex) in uniqueFaces) {
                var oldClusterId: String? = null
                var oldPersonId: String? = null
                var embBlob: ByteArray? = null
                var modelVersion = targetModelVersion
                var dim = BuffaloLFaceEngine.EMBEDDING_DIMENSION
                var priorSnapshot: StoredFace? = null

                db.rawQuery(
                    """SELECT cluster_id, person_id, embedding, model_version, embedding_dim,
                              box_left, box_top, box_right, box_bottom, detection_confidence, quality_score
                       FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?""".trimIndent(),
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                ).use { cursor ->
                    if (!cursor.moveToFirst()) continue
                    oldClusterId = if (cursor.isNull(0)) null else cursor.getString(0)
                    oldPersonId = if (cursor.isNull(1)) null else cursor.getString(1)
                    embBlob = cursor.getBlob(2)
                    modelVersion = cursor.getString(3).orEmpty().ifBlank { targetModelVersion }
                    dim = cursor.getInt(4).takeIf { it > 0 } ?: BuffaloLFaceEngine.EMBEDDING_DIMENSION
                    priorSnapshot = StoredFace(
                        mediaUri = mediaUri,
                        faceIndex = faceIndex,
                        clusterId = oldClusterId.orEmpty(),
                        embedding = embBlob?.let { bytesToFloats(it) } ?: FloatArray(0),
                        personId = oldPersonId,
                        boxLeft = cursor.getFloat(5),
                        boxTop = cursor.getFloat(6),
                        boxRight = cursor.getFloat(7),
                        boxBottom = cursor.getFloat(8),
                        confidence = cursor.getFloat(9),
                        quality = cursor.getFloat(10),
                        engineId = engineId,
                        modelVersion = modelVersion
                    )
                }
                priorSnapshot?.let { priorFaceSnapshots += it }

                if (targetClusterId == null) {
                    val createdClusterId = UUID.randomUUID().toString()
                    val clusterVals = ContentValues().apply {
                        put("id", createdClusterId)
                        put("person_id", targetPersonId)
                        put("display_name", targetName)
                        put("centroid", embBlob ?: ByteArray(0))
                        put("embedding_dim", dim)
                        put("engine_id", engineId)
                        put("model_version", modelVersion)
                        put("face_count", 0)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    db.insertOrThrow("clusters", null, clusterVals)
                    targetClusterId = createdClusterId
                    targetModelVersion = modelVersion
                }

                val faceVals = ContentValues().apply {
                    put("cluster_id", targetClusterId)
                    put("person_id", targetPersonId)
                }
                val rows = db.update(
                    "faces",
                    faceVals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                )
                if (rows > 0) {
                    syncVideoFaceTrack(db, engineId, mediaUri, faceIndex, targetPersonId, targetClusterId)
                    updatedCount++
                    val faceId = "${engineId}#${mediaUri}#${faceIndex}"
                    recordFeedback(db, "ASSIGN_FACE_TO_PERSON", faceId, targetPersonId, engineId = engineId)
                    val acceptedVals = ContentValues().apply { put("status", "accepted") }
                    db.update(
                        "review_suggestions",
                        acceptedVals,
                        "media_uri=? AND face_index=? AND engine_id=? AND suggested_person_id=? AND status='pending'",
                        arrayOf(mediaUri, faceIndex.toString(), engineId, targetPersonId)
                    )
                    val rejectedVals = ContentValues().apply { put("status", "rejected") }
                    db.update(
                        "review_suggestions",
                        rejectedVals,
                        "media_uri=? AND face_index=? AND engine_id=? AND suggested_person_id!=? AND status='pending'",
                        arrayOf(mediaUri, faceIndex.toString(), engineId, targetPersonId)
                    )
                    if (!oldClusterId.isNullOrBlank() && oldClusterId != targetClusterId) {
                        affectedOldClusters[oldClusterId!!] = modelVersion
                    }
                    if (!oldPersonId.isNullOrBlank() && oldPersonId != targetPersonId) {
                        affectedOldPeople.add(oldPersonId!!)
                    }
                }
            }

            if (updatedCount > 0) {
                targetClusterId?.let { recomputeCentroid(db, it, engineId, targetModelVersion) }
                affectedOldClusters.forEach { (clusterId, modelVer) ->
                    recomputeCentroid(db, clusterId, engineId, modelVer)
                }
                val removedOldPeople = mutableListOf<RestorablePersonRecord>()
                for (oldPersonId in affectedOldPeople) {
                    val snapshot = readRestorablePersonRecord(db, oldPersonId)
                    val deleted = db.delete(
                        "people",
                        "id=? AND NOT EXISTS (SELECT 1 FROM faces WHERE person_id=?) AND NOT EXISTS (SELECT 1 FROM pet_detections WHERE person_id=?)",
                        arrayOf(oldPersonId, oldPersonId, oldPersonId)
                    )
                    if (deleted > 0 && snapshot != null) {
                        removedOldPeople += snapshot
                    }
                }
                val personVals = ContentValues().apply { put("updated_at", now) }
                db.update("people", personVals, "id=?", arrayOf(targetPersonId))
                if (priorFaceSnapshots.isNotEmpty()) {
                    val label = targetName.ifBlank { "person" }
                    val basePayload = CorrectionHistoryCodec.encodeAssignFacesPayload(
                        AssignFacesUndoPayload(
                            targetPersonId = targetPersonId,
                            engineId = engineId,
                            previousFaces = priorFaceSnapshots
                        )
                    )
                    val payloadWithPeople = if (removedOldPeople.isNotEmpty()) {
                        JSONObject(basePayload).apply {
                            put("removedPeople", encodeRestorablePeopleArray(removedOldPeople))
                        }.toString()
                    } else {
                        basePayload
                    }
                    recordCorrectionHistory(
                        db = db,
                        engineId = engineId,
                        actionType = CorrectionActionType.ASSIGN_FACES,
                        summary = "Assigned $updatedCount face${if (updatedCount == 1) "" else "s"} to $label",
                        payloadJson = payloadWithPeople
                    )
                }
            }

            db.setTransactionSuccessful()
            return updatedCount
        } finally {
            db.endTransaction()
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    /**
     * Splits a selected batch of faces into a brand-new person (optionally named).
     * Returns the new person's ID, or null if no valid faces were moved.
     */
    @Synchronized
    fun splitFacesIntoNewPerson(
        faces: List<Pair<String, Int>>,
        newPersonName: String = "",
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): String? {
        val uniqueFaces = faces.distinct()
        if (uniqueFaces.isEmpty()) return null
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cleanName = newPersonName.trim().take(80)
            val now = System.currentTimeMillis()
            val newPersonId = UUID.randomUUID().toString()
            val newClusterId = UUID.randomUUID().toString()

            var firstMediaUri: String? = null
            var firstEmbBlob: ByteArray? = null
            var clusterModelVersion = BuffaloLFaceEngine.MODEL_VERSION
            var clusterDim = BuffaloLFaceEngine.EMBEDDING_DIMENSION
            val validFaces = mutableListOf<Triple<String, Int, Pair<String?, String?>>>()
            val priorFaceSnapshots = mutableListOf<StoredFace>()

            for ((mediaUri, faceIndex) in uniqueFaces) {
                db.rawQuery(
                    """SELECT cluster_id, person_id, embedding, model_version, embedding_dim,
                              box_left, box_top, box_right, box_bottom, detection_confidence, quality_score
                       FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?""".trimIndent(),
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val oldCluster = if (cursor.isNull(0)) null else cursor.getString(0)
                        val oldPerson = if (cursor.isNull(1)) null else cursor.getString(1)
                        val blob = cursor.getBlob(2)
                        val mv = cursor.getString(3).orEmpty().ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                        if (firstMediaUri == null) {
                            firstMediaUri = mediaUri
                            firstEmbBlob = blob
                            clusterModelVersion = mv
                            clusterDim = cursor.getInt(4).takeIf { it > 0 } ?: BuffaloLFaceEngine.EMBEDDING_DIMENSION
                        }
                        priorFaceSnapshots += StoredFace(
                            mediaUri = mediaUri,
                            faceIndex = faceIndex,
                            clusterId = oldCluster.orEmpty(),
                            embedding = bytesToFloats(blob),
                            personId = oldPerson,
                            boxLeft = cursor.getFloat(5),
                            boxTop = cursor.getFloat(6),
                            boxRight = cursor.getFloat(7),
                            boxBottom = cursor.getFloat(8),
                            confidence = cursor.getFloat(9),
                            quality = cursor.getFloat(10),
                            engineId = engineId,
                            modelVersion = mv
                        )
                        validFaces.add(Triple(mediaUri, faceIndex, oldCluster to oldPerson))
                    }
                }
            }

            if (validFaces.isEmpty() || firstMediaUri == null) return null

            val personVals = ContentValues().apply {
                put("id", newPersonId)
                put("name", cleanName)
                put("cover_media_uri", firstMediaUri)
                put("is_hidden", 0)
                put("engine_id", engineId)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("people", null, personVals)

            val clusterVals = ContentValues().apply {
                put("id", newClusterId)
                put("person_id", newPersonId)
                put("display_name", cleanName)
                put("centroid", firstEmbBlob ?: ByteArray(0))
                put("embedding_dim", clusterDim)
                put("engine_id", engineId)
                put("model_version", clusterModelVersion)
                put("face_count", validFaces.size)
                put("created_at", now)
                put("updated_at", now)
            }
            db.insertOrThrow("clusters", null, clusterVals)

            val affectedOldClusters = LinkedHashSet<String>()
            val affectedOldPeople = LinkedHashSet<String>()

            for ((mediaUri, faceIndex, oldLinks) in validFaces) {
                val (oldCluster, oldPerson) = oldLinks
                val faceVals = ContentValues().apply {
                    put("cluster_id", newClusterId)
                    put("person_id", newPersonId)
                }
                db.update(
                    "faces",
                    faceVals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                )
                syncVideoFaceTrack(db, engineId, mediaUri, faceIndex, newPersonId, newClusterId)
                val faceId = "${engineId}#${mediaUri}#${faceIndex}"
                if (!oldPerson.isNullOrBlank()) {
                    recordFeedback(db, "REMOVE_FACE_FROM_PERSON", faceId, oldPerson, engineId = engineId)
                    affectedOldPeople.add(oldPerson)
                }
                recordFeedback(db, "ASSIGN_FACE_TO_PERSON", faceId, newPersonId, engineId = engineId)
                if (!oldCluster.isNullOrBlank()) {
                    affectedOldClusters.add(oldCluster)
                }
            }

            recomputeCentroid(db, newClusterId, engineId, clusterModelVersion)
            for (oldCluster in affectedOldClusters) {
                recomputeCentroid(db, oldCluster, engineId, clusterModelVersion)
            }
            val removedOldPeople = mutableListOf<RestorablePersonRecord>()
            for (oldPerson in affectedOldPeople) {
                val snapshot = readRestorablePersonRecord(db, oldPerson)
                val deleted = db.delete(
                    "people",
                    "id=? AND NOT EXISTS (SELECT 1 FROM faces WHERE person_id=?) AND NOT EXISTS (SELECT 1 FROM pet_detections WHERE person_id=?)",
                    arrayOf(oldPerson, oldPerson, oldPerson)
                )
                if (deleted > 0 && snapshot != null) {
                    removedOldPeople += snapshot
                }
            }
            if (priorFaceSnapshots.isNotEmpty()) {
                val label = cleanName.ifBlank { "new person" }
                val basePayload = CorrectionHistoryCodec.encodeSplitFacesPayload(
                    SplitFacesUndoPayload(
                        createdPersonId = newPersonId,
                        engineId = engineId,
                        previousFaces = priorFaceSnapshots
                    )
                )
                val payloadWithPeople = if (removedOldPeople.isNotEmpty()) {
                    JSONObject(basePayload).apply {
                        put("removedPeople", encodeRestorablePeopleArray(removedOldPeople))
                    }.toString()
                } else {
                    basePayload
                }
                recordCorrectionHistory(
                    db = db,
                    engineId = engineId,
                    actionType = CorrectionActionType.SPLIT_FACES,
                    summary = "Split ${priorFaceSnapshots.size} face${if (priorFaceSnapshots.size == 1) "" else "s"} into $label",
                    payloadJson = payloadWithPeople
                )
            }

            db.setTransactionSuccessful()
            return newPersonId
        } finally {
            db.endTransaction()
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    /**
     * Batch-removes multiple faces from their current person(s), returning count removed.
     */
    @Synchronized
    fun removeFacesFromPerson(
        faces: List<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int {
        var removed = 0
        for ((mediaUri, faceIndex) in faces.distinct()) {
            if (removeFaceFromPerson(mediaUri, faceIndex, engineId)) {
                removed++
            }
        }
        return removed
    }

    /**
     * Lists sub-clusters belonging to a person so incorrect sub-groups can be split cleanly.
     */
    fun clustersForPerson(
        personId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<FaceClusterSummary> {
        val result = mutableListOf<FaceClusterSummary>()
        readableDatabase.rawQuery(
            """SELECT c.id, c.display_name, COUNT(f.media_uri) AS cnt, MIN(f.media_uri) AS sample_uri
               FROM clusters c
               JOIN faces f ON f.cluster_id = c.id AND f.engine_id = c.engine_id
               WHERE c.person_id = ? AND c.engine_id = ?
               GROUP BY c.id
               HAVING cnt > 0
               ORDER BY cnt DESC""".trimIndent(),
            arrayOf(personId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += FaceClusterSummary(
                    id = cursor.getString(0),
                    displayName = cursor.getString(1).orEmpty(),
                    faceCount = cursor.getInt(2),
                    sampleUri = if (cursor.isNull(3)) null else cursor.getString(3)
                )
            }
        }
        return result
    }

    /**
     * Lightweight count of unidentified faces (unassigned or belonging to unnamed, non-hidden groups).
     * Never reads or deserializes embedding BLOBs.
     */
    fun countUnknownFaces(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        availableUris: Set<String>? = null
    ): Int {
        if (availableUris == null) {
            return readableDatabase.rawQuery(
                """SELECT COUNT(*)
                   FROM faces f
                   LEFT JOIN people p ON f.person_id = p.id
                   WHERE f.engine_id = ?
                     AND (
                         f.person_id IS NULL
                         OR (
                             COALESCE(p.is_hidden, 0) = 0
                             AND (COALESCE(TRIM(p.name), '') = '' OR LOWER(TRIM(p.name)) = 'unknown')
                         )
                     )""".trimIndent(),
                arrayOf(engineId)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }
        if (availableUris.isEmpty()) return 0
        var count = 0
        readableDatabase.rawQuery(
            """SELECT f.media_uri
               FROM faces f
               LEFT JOIN people p ON f.person_id = p.id
               WHERE f.engine_id = ?
                 AND (
                     f.person_id IS NULL
                     OR (
                         COALESCE(p.is_hidden, 0) = 0
                         AND (COALESCE(TRIM(p.name), '') = '' OR LOWER(TRIM(p.name)) = 'unknown')
                     )
                 )""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0) ?: continue
                if (uri in availableUris) count++
            }
        }
        return count
    }

    /**
     * Returns all unidentified faces (unassigned or belonging to unnamed, non-hidden groups)
     * for the dedicated Unknown Faces collection.
     */
    fun getUnknownFaces(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        availableUris: Set<String>? = null,
        includeEmbeddings: Boolean = true
    ): List<StoredFace> {
        val result = mutableListOf<StoredFace>()
        val embeddingColumn = if (includeEmbeddings) "f.embedding" else "NULL"
        readableDatabase.rawQuery(
            """SELECT f.media_uri, f.face_index, f.cluster_id, $embeddingColumn, f.person_id,
                      f.box_left, f.box_top, f.box_right, f.box_bottom, f.detection_confidence,
                      f.quality_score, f.engine_id, f.model_version
               FROM faces f
               LEFT JOIN people p ON f.person_id = p.id
               WHERE f.engine_id = ?
                 AND (
                     f.person_id IS NULL
                     OR (
                         COALESCE(p.is_hidden, 0) = 0
                         AND (COALESCE(TRIM(p.name), '') = '' OR LOWER(TRIM(p.name)) = 'unknown')
                     )
                 )
               ORDER BY f.created_at DESC, f.media_uri DESC, f.face_index ASC""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val uri = cursor.getString(0)
                if (availableUris != null && uri !in availableUris) continue
                val emb = if (includeEmbeddings && !cursor.isNull(3)) bytesToFloats(cursor.getBlob(3)) else FloatArray(0)
                result += StoredFace(
                    mediaUri = uri,
                    faceIndex = cursor.getInt(1),
                    clusterId = cursor.getString(2).orEmpty(),
                    embedding = emb,
                    personId = if (cursor.isNull(4)) null else cursor.getString(4),
                    boxLeft = cursor.getFloat(5),
                    boxTop = cursor.getFloat(6),
                    boxRight = cursor.getFloat(7),
                    boxBottom = cursor.getFloat(8),
                    confidence = cursor.getFloat(9),
                    quality = cursor.getFloat(10),
                    engineId = cursor.getString(11).orEmpty(),
                    modelVersion = cursor.getString(12).orEmpty()
                )
            }
        }
        return result
    }

    @Synchronized
    fun setPersonHidden(personId: String, isHidden: Boolean) {
        val vals = ContentValues().apply {
            put("is_hidden", if (isHidden) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun setPersonCover(personId: String, mediaUri: String) {
        val db = writableDatabase
        val selectedFace = db.rawQuery(
            """SELECT face_id, face_index FROM faces
               WHERE person_id=? AND media_uri=?
               ORDER BY quality_score DESC, detection_confidence DESC,
                        ((box_right - box_left) * (box_bottom - box_top)) DESC,
                        face_index ASC
               LIMIT 1""".trimIndent(),
            arrayOf(personId, mediaUri)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) to cursor.getInt(1) else null
        }
        val vals = ContentValues().apply {
            put("cover_media_uri", mediaUri)
            // A cover photo is not necessarily a detected face. Only replace the stable
            // representative-face ID/index if that photo contains a face for this person.
            if (selectedFace != null) {
                put("cover_face_id", selectedFace.first)
                put("cover_face_index", selectedFace.second)
            }
            put("updated_at", System.currentTimeMillis())
        }
        db.update("people", vals, "id=?", arrayOf(personId))
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }



    fun unassignedFaceCount(engineId: String, modelVersion: String): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM faces WHERE engine_id=? AND model_version=? AND person_id IS NULL",
            arrayOf(engineId, modelVersion)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    fun faceEmbeddingCount(engineId: String, modelVersion: String): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM faces WHERE engine_id=? AND model_version=?", arrayOf(engineId, modelVersion))
            .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }

    fun isGroupingRequired(engineId: String, modelVersion: String, strategyVersion: Int): Boolean {
        val count = faceEmbeddingCount(engineId, modelVersion)
        if (count == 0) return false
        return readableDatabase.rawQuery(
            "SELECT status, strategy_version, face_count FROM grouping_state WHERE engine_id=? AND model_version=? LIMIT 1",
            arrayOf(engineId, modelVersion)
        ).use { cursor ->
            !cursor.moveToFirst() || cursor.getString(0) != "completed" ||
                cursor.getInt(1) != strategyVersion || cursor.getInt(2) != count
        }
    }

    fun groupingFailure(engineId: String, modelVersion: String, strategyVersion: Int): String? =
        readableDatabase.rawQuery(
            "SELECT error_message FROM grouping_state WHERE engine_id=? AND model_version=? AND strategy_version=? AND status='failed' LIMIT 1",
            arrayOf(engineId, modelVersion, strategyVersion.toString())
        ).use { cursor ->
            if (!cursor.moveToFirst()) null
            else cursor.getString(0)?.takeIf { it.isNotBlank() } ?: "Grouping failed"
        }

    @Synchronized
    fun markGroupingPending(engineId: String, modelVersion: String, strategyVersion: Int,
        faceCount: Int = faceEmbeddingCount(engineId, modelVersion)
    ) = saveGroupingState(engineId, modelVersion, strategyVersion, "pending", 0, faceCount, null)

    @Synchronized
    fun markGroupingCompleted(engineId: String, modelVersion: String, strategyVersion: Int, groupedPeople: Int,
        faceCount: Int = faceEmbeddingCount(engineId, modelVersion)
    ) = saveGroupingState(engineId, modelVersion, strategyVersion, "completed", groupedPeople, faceCount, null)

    @Synchronized
    fun markGroupingFailed(engineId: String, modelVersion: String, strategyVersion: Int, errorMessage: String,
        faceCount: Int = faceEmbeddingCount(engineId, modelVersion)
    ) = saveGroupingState(engineId, modelVersion, strategyVersion, "failed", 0, faceCount, errorMessage)

    private fun saveGroupingState(engineId: String, modelVersion: String, strategyVersion: Int, status: String,
        groupedPeople: Int, faceCount: Int, errorMessage: String?
    ) {
        val values = ContentValues().apply {
            put("engine_id", engineId); put("model_version", modelVersion)
            put("strategy_version", strategyVersion); put("status", status)
            put("grouped_people", groupedPeople); put("face_count", faceCount)
            if (errorMessage == null) putNull("error_message") else put("error_message", errorMessage)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("grouping_state", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Remove only empty unnamed people without a cluster, face, or manual-feedback reference. */
    internal fun pruneEmptyAutoPeople(db: SQLiteDatabase, engineId: String): Int =
        db.delete("people",
            """engine_id=? AND COALESCE(TRIM(name), '')='' AND is_hidden=0
               AND NOT EXISTS (SELECT 1 FROM faces f WHERE f.engine_id=people.engine_id AND f.person_id=people.id)
               AND NOT EXISTS (SELECT 1 FROM clusters c WHERE c.engine_id=people.engine_id AND c.person_id=people.id)
               AND NOT EXISTS (SELECT 1 FROM pet_detections pd WHERE pd.engine_id=people.engine_id AND pd.person_id=people.id)
               AND NOT EXISTS (SELECT 1 FROM face_feedback fb WHERE fb.engine_id=people.engine_id
                   AND (fb.source_id=people.id OR fb.target_id=people.id))""".trimIndent(),
            arrayOf(engineId))

    /**
     * Keep a single representative face for each person. Explicit cover selection sets
     * cover_face_id directly; otherwise choose the highest-quality observation deterministically.
     */
    @Synchronized
    private val backgroundMaintenanceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val coverBackfillInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Cheap read-only check for missing person covers; if any exist and indexing is not holding
     * the write lock, schedules `ensurePersonCovers` asynchronously so UI reads never stall on
     * SQLite's 15-second write busy_timeout.
     */
    private fun scheduleMissingCoversBackfillIfNeeded(engineId: String) {
        val versionBefore = FaceStoreEvents.currentVersion()
        if (coversEnsuredVersionByEngine[engineId] == versionBefore) return
        if (FaceProcessingCoordinator.isProcessingActive.value) return
        val hasMissing = runCatching {
            readableDatabase.rawQuery(
                """SELECT 1 FROM people p
                   WHERE p.engine_id = ?
                     AND p.cover_face_id IS NULL
                     AND EXISTS (SELECT 1 FROM faces f WHERE f.person_id = p.id AND f.engine_id = p.engine_id)
                   LIMIT 1""".trimIndent(),
                arrayOf(engineId)
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
        if (!hasMissing) {
            coversEnsuredVersionByEngine[engineId] = versionBefore
            return
        }
        if (!coverBackfillInFlight.add(engineId)) return
        backgroundMaintenanceScope.launch {
            try {
                if (!FaceProcessingCoordinator.isProcessingActive.value) {
                    ensurePersonCovers(engineId)
                    clearPeopleMemoryCache()
                    FaceStoreEvents.notifyPeopleUpdated()
                }
            } catch (_: Throwable) {
                // Non-fatal: will retry on next idle load
            } finally {
                coverBackfillInFlight.remove(engineId)
            }
        }
    }

    fun ensurePersonCovers(engineId: String) {
        val versionBefore = FaceStoreEvents.currentVersion()
        if (coversEnsuredVersionByEngine[engineId] == versionBefore) return
        val db = writableDatabase
        db.execSQL(
            """UPDATE people
               SET cover_face_id = (
                   SELECT best_face.face_id
                   FROM faces best_face
                   WHERE best_face.person_id = people.id
                     AND best_face.engine_id = people.engine_id
                   ORDER BY best_face.quality_score DESC,
                            best_face.detection_confidence DESC,
                            ((best_face.box_right - best_face.box_left) *
                             (best_face.box_bottom - best_face.box_top)) DESC,
                            best_face.media_uri ASC, best_face.face_index ASC
                   LIMIT 1
               )
               WHERE people.engine_id = ?
                 AND EXISTS (
                    SELECT 1 FROM faces f
                    WHERE f.person_id = people.id AND f.engine_id = people.engine_id
                 )
                 AND (
                    people.cover_face_id IS NULL OR
                    NOT EXISTS (
                        SELECT 1 FROM faces current_face
                        WHERE current_face.face_id = people.cover_face_id
                          AND current_face.person_id = people.id
                          AND current_face.engine_id = people.engine_id
                    )
                 )""".trimIndent(),
            arrayOf(engineId)
        )
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            coversEnsuredVersionByEngine[engineId] = versionBefore
        }
    }

    // --- Query APIs ---

    fun personSummaries(
        includeHidden: Boolean = false,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<PersonSummary> {
        scheduleMissingCoversBackfillIfNeeded(engineId)
        val result = mutableListOf<PersonSummary>()
        val hiddenClause = if (includeHidden) "WHERE p.engine_id = ?" else "WHERE p.engine_id = ? AND p.is_hidden = 0"
        readableDatabase.rawQuery(
            """SELECT p.id, p.name,
                      (COALESCE(fc.cnt, 0) + COALESCE(pc.cnt, 0)) AS face_count,
                      COALESCE(NULLIF(p.cover_media_uri, ''), portrait_bounds.media_uri, pc.sample_uri) AS sample_uri,
                      portrait_bounds.media_uri AS portrait_uri,
                      portrait_bounds.face_index AS portrait_face_index,
                      p.is_hidden,
                      COALESCE(cc.cnt, 0) AS cluster_count,
                      p.updated_at,
                      p.engine_id,
                      portrait_bounds.box_left,
                      portrait_bounds.box_top,
                      portrait_bounds.box_right,
                      portrait_bounds.box_bottom,
                      COALESCE(p.is_pinned, 0),
                      COALESCE(p.is_me, 0),
                      COALESCE(p.is_pet, 0),
                      COALESCE(p.show_less, 0),
                      COALESCE(p.relationship, ''),
                      COALESCE(p.aliases, ''),
                      COALESCE(p.birthday, ''),
                      COALESCE(p.entity_type, 'human'),
                      COALESCE(p.pet_species, ''),
                      COALESCE(p.auto_detected_pet, 0),
                      COALESCE(p.pet_confidence, 0.0),
                      COALESCE(p.allow_recognition, 1),
                      COALESCE(p.allow_memories, 1),
                      COALESCE(p.allow_search, 1)
               FROM people p
               LEFT JOIN (
                   SELECT person_id, COUNT(*) AS cnt
                   FROM faces
                   WHERE engine_id = ? AND person_id IS NOT NULL
                   GROUP BY person_id
               ) fc ON fc.person_id = p.id
               LEFT JOIN (
                   SELECT person_id, COUNT(*) AS cnt
                   FROM clusters
                   WHERE engine_id = ? AND person_id IS NOT NULL
                   GROUP BY person_id
               ) cc ON cc.person_id = p.id
               LEFT JOIN (
                   SELECT person_id, COUNT(*) AS cnt, MIN(media_uri) AS sample_uri
                   FROM pet_detections
                   WHERE engine_id = ? AND person_id IS NOT NULL
                   GROUP BY person_id
               ) pc ON pc.person_id = p.id
               LEFT JOIN faces portrait_bounds
                 ON portrait_bounds.face_id = p.cover_face_id
                 AND portrait_bounds.person_id = p.id
                 AND portrait_bounds.engine_id = p.engine_id
               $hiddenClause
                 AND (COALESCE(fc.cnt, 0) + COALESCE(pc.cnt, 0)) > 0
               ORDER BY COALESCE(p.is_pinned, 0) DESC, face_count DESC, p.updated_at DESC""".trimIndent(),
            arrayOf(engineId, engineId, engineId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val rawName = cursor.getString(1).orEmpty()
                val faceCount = cursor.getInt(2)
                val sampleUri = if (cursor.isNull(3)) null else cursor.getString(3)
                val portraitUri = if (cursor.isNull(4)) null else cursor.getString(4)
                val portraitFaceIndex = if (cursor.isNull(5)) null else cursor.getInt(5)
                val isHidden = cursor.getInt(6) == 1
                val clusterCount = cursor.getInt(7)
                val updatedAt = cursor.getLong(8)
                val engId = cursor.getString(9).orEmpty()
                val bounds = if (
                    cursor.isNull(10) || cursor.isNull(11) ||
                    cursor.isNull(12) || cursor.isNull(13)
                ) {
                    null
                } else {
                    val left = cursor.getFloat(10)
                    val top = cursor.getFloat(11)
                    val right = cursor.getFloat(12)
                    val bottom = cursor.getFloat(13)
                    if (right > left && bottom > top) RectF(left, top, right, bottom) else null
                }
                val isNamed = rawName.isNotBlank() && !rawName.equals("Unknown", ignoreCase = true)
                val isPinned = cursor.getInt(14) == 1
                val isMe = cursor.getInt(15) == 1
                val isPet = cursor.getInt(16) == 1
                val showLess = cursor.getInt(17) == 1
                val relationship = cursor.getString(18).orEmpty()
                val aliases = cursor.getString(19).orEmpty()
                val birthday = cursor.getString(20).orEmpty()
                val entityType = cursor.getString(21).orEmpty().ifBlank { "human" }
                val petSpecies = cursor.getString(22).orEmpty()
                val isAutoDetectedPet = cursor.getInt(23) == 1
                val petConfidence = cursor.getFloat(24)
                val allowRecognition = cursor.getInt(25) == 1
                val allowMemories = cursor.getInt(26) == 1
                val allowSearch = cursor.getInt(27) == 1
                result += PersonSummary(
                    id = id,
                    displayName = rawName,
                    faceCount = faceCount,
                    sampleUri = sampleUri,
                    isHidden = isHidden,
                    isNamed = isNamed,
                    clusterCount = clusterCount,
                    updatedAt = updatedAt,
                    engineId = engId,
                    portraitUri = portraitUri,
                    portraitFaceIndex = portraitFaceIndex,
                    portraitBounds = bounds,
                    isPinned = isPinned,
                    isMe = isMe,
                    isPet = isPet || entityType == "pet",
                    entityType = entityType,
                    petSpecies = petSpecies,
                    isAutoDetectedPet = isAutoDetectedPet,
                    petConfidence = petConfidence,
                    showLess = showLess,
                    allowRecognition = allowRecognition,
                    allowMemories = allowMemories,
                    allowSearch = allowSearch,
                    relationship = relationship,
                    aliases = aliases,
                    birthday = birthday
                )
            }
        }
        return result
    }

    fun summaries(engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<FaceClusterSummary> {
        val people = personSummaries(includeHidden = false, engineId = engineId)
        return people.map { p ->
            FaceClusterSummary(
                id = p.id,
                displayName = p.displayName,
                faceCount = p.faceCount,
                sampleUri = p.sampleUri
            )
        }
    }


    /** Lightweight per-person photo counts/URIs; never reads embedding BLOBs. */
    private fun loadRawPersonMediaIndexCached(engineId: String): Map<String, Map<String, Int>> {
        val currentVersion = FaceStoreEvents.currentVersion()
        rawMediaIndexCacheByEngine[engineId]?.takeIf { it.version == currentVersion }?.let {
            return it.byPersonUriCount
        }
        val versionBefore = FaceStoreEvents.currentVersion()
        val raw = linkedMapOf<String, MutableMap<String, Int>>()
        readableDatabase.rawQuery(
            """SELECT person_id, media_uri, COUNT(*) FROM faces
               WHERE engine_id=? AND person_id IS NOT NULL
               GROUP BY person_id, media_uri""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val personId = cursor.getString(0) ?: continue
                val uri = cursor.getString(1) ?: continue
                val count = cursor.getInt(2)
                val uriMap = raw.getOrPut(personId) { linkedMapOf() }
                uriMap[uri] = (uriMap[uri] ?: 0) + count
            }
        }
        readableDatabase.rawQuery(
            """SELECT person_id, media_uri, COUNT(*) FROM pet_detections
               WHERE engine_id=? AND person_id IS NOT NULL
               GROUP BY person_id, media_uri""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val personId = cursor.getString(0) ?: continue
                val uri = cursor.getString(1) ?: continue
                val count = cursor.getInt(2)
                val uriMap = raw.getOrPut(personId) { linkedMapOf() }
                uriMap[uri] = (uriMap[uri] ?: 0) + count
            }
        }
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            rawMediaIndexCacheByEngine[engineId] = CachedRawMediaIndexEntry(
                byPersonUriCount = raw,
                version = versionBefore
            )
        }
        return raw
    }

    fun personMediaIndex(engineId: String, mediaUris: Collection<String>): Map<String, PersonMediaIndex> {
        if (mediaUris.isEmpty()) return emptyMap()
        val allowedUris = mediaUris as? Set<String> ?: mediaUris.toHashSet()
        val raw = loadRawPersonMediaIndexCached(engineId)
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, PersonMediaIndex>(raw.size)
        for ((personId, uriCounts) in raw) {
            var total = 0
            var matched: LinkedHashSet<String>? = null
            for ((uri, count) in uriCounts) {
                if (uri in allowedUris) {
                    total += count
                    val set = matched ?: LinkedHashSet<String>().also { matched = it }
                    set.add(uri)
                }
            }
            if (total > 0 && matched != null) {
                out[personId] = PersonMediaIndex(total, matched!!)
            }
        }
        return out
    }

    fun facesForCluster(
        clusterOrPersonId: String,
        engineId: String? = null,
        includeEmbeddings: Boolean = true
    ): List<StoredFace> {
        val result = mutableListOf<StoredFace>()
        val engineClause = if (engineId != null) "AND engine_id=?" else ""
        val args = if (engineId != null) arrayOf(clusterOrPersonId, clusterOrPersonId, engineId)
            else arrayOf(clusterOrPersonId, clusterOrPersonId)
        val embeddingColumn = if (includeEmbeddings) "embedding" else "NULL"

        readableDatabase.rawQuery(
            """SELECT media_uri, face_index, cluster_id, $embeddingColumn, person_id,
                      box_left, box_top, box_right, box_bottom, detection_confidence,
                      quality_score, engine_id, model_version
               FROM faces
               WHERE (person_id=? OR cluster_id=?) $engineClause""",
            args
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val emb = if (includeEmbeddings && !cursor.isNull(3)) bytesToFloats(cursor.getBlob(3)) else FloatArray(0)
                result += StoredFace(
                    mediaUri = cursor.getString(0),
                    faceIndex = cursor.getInt(1),
                    clusterId = cursor.getString(2).orEmpty(),
                    embedding = emb,
                    personId = if (cursor.isNull(4)) null else cursor.getString(4),
                    boxLeft = cursor.getFloat(5),
                    boxTop = cursor.getFloat(6),
                    boxRight = cursor.getFloat(7),
                    boxBottom = cursor.getFloat(8),
                    confidence = cursor.getFloat(9),
                    quality = cursor.getFloat(10),
                    engineId = cursor.getString(11).orEmpty(),
                    modelVersion = cursor.getString(12).orEmpty()
                )
            }
        }
        return result
    }

    /**
     * Returns only user-named people already assigned to faces in this media item.
     * This lookup is read-only and avoids loading face embeddings during AI analysis.
     */
    fun namedPeopleForMedia(
        mediaUri: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<String> {
        val names = linkedSetOf<String>()
        readableDatabase.rawQuery(
            """SELECT DISTINCT TRIM(p.name)
               FROM faces f
               LEFT JOIN clusters c ON f.cluster_id = c.id AND f.engine_id = c.engine_id
               INNER JOIN people p
                   ON COALESCE(f.person_id, c.person_id, NULLIF(f.cluster_id, '')) = p.id
                  AND f.engine_id = p.engine_id
               WHERE f.media_uri = ? AND f.engine_id = ?
                 AND p.name IS NOT NULL AND TRIM(p.name) <> ''
               ORDER BY TRIM(p.name) COLLATE NOCASE""".trimIndent(),
            arrayOf(mediaUri, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)?.trim().orEmpty()
                if (name.isNotBlank() && !name.equals("Unknown", ignoreCase = true)) {
                    names.add(name)
                }
            }
        }
        return names.toList()
    }

    fun facesForMedia(mediaUri: String, engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<DetectedMediaFace> {
        val cacheKey = "$engineId|$mediaUri"
        val currentVersion = FaceStoreEvents.currentVersion()
        mediaFacesCache[cacheKey]?.takeIf { it.version == currentVersion }?.let { return it.faces }

        val versionBefore = FaceStoreEvents.currentVersion()
        ensurePersonCovers(engineId)
        val result = mutableListOf<DetectedMediaFace>()
        readableDatabase.rawQuery(
            """SELECT f.media_uri, f.face_index, f.cluster_id, COALESCE(NULLIF(TRIM(p.name), ''), ''),
                      COALESCE(f.person_id, c.person_id, NULLIF(f.cluster_id, '')), f.box_left, f.box_top, f.box_right, f.box_bottom, f.engine_id,
                      portrait.media_uri, portrait.face_index
               FROM faces f
               LEFT JOIN clusters c ON f.cluster_id = c.id AND f.engine_id = c.engine_id
               LEFT JOIN people p ON COALESCE(f.person_id, c.person_id, NULLIF(f.cluster_id, '')) = p.id AND f.engine_id = p.engine_id
               LEFT JOIN faces portrait ON portrait.face_id = p.cover_face_id
                    AND portrait.person_id = p.id AND portrait.engine_id = p.engine_id
               WHERE f.media_uri = ? AND f.engine_id = ?
               ORDER BY f.face_index""".trimIndent(),
            arrayOf(mediaUri, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val boxLeft = cursor.getFloat(5)
                val boxTop = cursor.getFloat(6)
                val boxRight = cursor.getFloat(7)
                val boxBottom = cursor.getFloat(8)
                if (boxRight <= boxLeft || boxBottom <= boxTop) continue
                result += DetectedMediaFace(
                    mediaUri = cursor.getString(0),
                    faceIndex = cursor.getInt(1),
                    clusterId = cursor.getString(2).orEmpty(),
                    displayName = cursor.getString(3).orEmpty().trim(),
                    personId = if (cursor.isNull(4)) null else cursor.getString(4),
                    boxLeft = boxLeft,
                    boxTop = boxTop,
                    boxRight = boxRight,
                    boxBottom = boxBottom,
                    engineId = cursor.getString(9).orEmpty(),
                    portraitMediaUri = if (cursor.isNull(10)) null else cursor.getString(10),
                    portraitFaceIndex = if (cursor.isNull(11)) null else cursor.getInt(11)
                )
            }
        }
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            if (mediaFacesCache.size >= 256) {
                mediaFacesCache.clear()
            }
            mediaFacesCache[cacheKey] = CachedMediaFacesEntry(result, versionBefore)
        }
        return result
    }

    // --- Cross-Engine Detection Comparison Mechanism ---

    fun findCommonIndexedMediaUri(
        engineA: String = BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = EnteFaceConstants.ENGINE_ID
    ): String? {
        val sql = """
            SELECT m1.media_uri 
            FROM indexed_media m1 
            INNER JOIN indexed_media m2 ON m1.media_uri = m2.media_uri 
            WHERE m1.engine_id = ? AND m2.engine_id = ? AND m1.status='done' AND m2.status='done'
            LIMIT 1
        """
        return readableDatabase.rawQuery(sql, arrayOf(engineA, engineB)).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    private fun collectAffectedClustersForQuery(
        db: SQLiteDatabase,
        whereClause: String,
        whereArgs: Array<String>
    ): MutableSet<AffectedClusterKey> {
        val affected = LinkedHashSet<AffectedClusterKey>()
        db.rawQuery(
            "SELECT DISTINCT cluster_id, engine_id, model_version FROM faces WHERE $whereClause",
            whereArgs
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val cId = if (cursor.isNull(0)) null else cursor.getString(0)
                val engId = if (cursor.isNull(1)) null else cursor.getString(1)
                val mv = if (cursor.isNull(2)) null else cursor.getString(2)
                if (!cId.isNullOrBlank() && !engId.isNullOrBlank() && !mv.isNullOrBlank()) {
                    affected += AffectedClusterKey(cId, engId, mv)
                }
            }
        }
        return affected
    }

    private fun reconcileAfterFaceDeletion(
        db: SQLiteDatabase,
        affectedClusters: Collection<AffectedClusterKey>,
        affectedEngines: Collection<String>,
        removedFaceIds: Collection<String> = emptyList()
    ) {
        for (key in affectedClusters) {
            recomputeCentroid(db, key.clusterId, key.engineId, key.modelVersion)
        }
        if (removedFaceIds.isNotEmpty()) {
            val clearCover = ContentValues().apply {
                putNull("cover_media_uri")
                putNull("cover_face_id")
                putNull("cover_face_index")
                put("updated_at", System.currentTimeMillis())
            }
            for (batch in removedFaceIds.distinct().chunked(500)) {
                val placeholders = batch.joinToString(",") { "?" }
                db.update("people", clearCover, "cover_face_id IN ($placeholders)", batch.toTypedArray())
            }
        }
        for (engineId in affectedEngines) {
            pruneEmptyAutoPeople(db, engineId)
            db.delete(
                "review_suggestions",
                "engine_id=? AND status='pending' AND NOT EXISTS (SELECT 1 FROM people p WHERE p.id=review_suggestions.suggested_person_id AND p.engine_id=review_suggestions.engine_id)",
                arrayOf(engineId)
            )
        }
    }

    @Synchronized
    fun pruneStaleFacesForMedia(mediaUri: String, engineId: String, currentFaceCount: Int) {
        val db = writableDatabase
        var deleted = 0
        db.beginTransaction()
        try {
            val whereClause = "media_uri=? AND engine_id=? AND face_index >= ?"
            val args = arrayOf(mediaUri, engineId, currentFaceCount.toString())
            val affectedClusters = collectAffectedClustersForQuery(db, "$whereClause AND cluster_id IS NOT NULL", args)
            val removedFaceIds = mutableListOf<String>()
            db.rawQuery("SELECT face_id FROM faces WHERE $whereClause AND face_id IS NOT NULL", args).use { c ->
                while (c.moveToNext()) c.getString(0)?.let { removedFaceIds += it }
            }
            deleted = db.delete("faces", whereClause, args)
            if (deleted > 0) {
                db.delete("face_metrics_v2", whereClause, args)
                db.delete("review_suggestions", whereClause, args)
                reconcileAfterFaceDeletion(db, affectedClusters, setOf(engineId), removedFaceIds)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (deleted > 0) {
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyMediaUpdated(mediaUri)
        }
    }

    @Synchronized
    fun pruneStaleFacesForMedia(mediaUri: String, engineId: String, keptIndices: Collection<Int>) {
        val db = writableDatabase
        var deleted = 0
        db.beginTransaction()
        try {
            val (whereClause, args) = if (keptIndices.isEmpty()) {
                "media_uri=? AND engine_id=?" to arrayOf(mediaUri, engineId)
            } else {
                val placeholders = keptIndices.joinToString(",") { "?" }
                val a = arrayOf(mediaUri, engineId) + keptIndices.map { it.toString() }.toTypedArray()
                "media_uri=? AND engine_id=? AND face_index NOT IN ($placeholders)" to a
            }
            val affectedClusters = collectAffectedClustersForQuery(db, "$whereClause AND cluster_id IS NOT NULL", args)
            val removedFaceIds = mutableListOf<String>()
            db.rawQuery("SELECT face_id FROM faces WHERE $whereClause AND face_id IS NOT NULL", args).use { c ->
                while (c.moveToNext()) c.getString(0)?.let { removedFaceIds += it }
            }
            deleted = db.delete("faces", whereClause, args)
            if (deleted > 0) {
                db.delete("face_metrics_v2", whereClause, args)
                db.delete("review_suggestions", whereClause, args)
                reconcileAfterFaceDeletion(db, affectedClusters, setOf(engineId), removedFaceIds)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (deleted > 0) {
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyMediaUpdated(mediaUri)
        }
    }

    @Synchronized
    fun deleteMediaCompletely(mediaUris: Collection<String>) {
        val uniqueUris = mediaUris.distinct()
        if (uniqueUris.isEmpty()) return
        val db = writableDatabase
        val clearCover = ContentValues().apply {
            putNull("cover_media_uri")
            putNull("cover_face_id")
            putNull("cover_face_index")
            put("updated_at", System.currentTimeMillis())
        }
        db.beginTransaction()
        try {
            val affectedClusters = LinkedHashSet<AffectedClusterKey>()
            val affectedEngines = LinkedHashSet<String>()
            for (batch in uniqueUris.chunked(500)) {
                val placeholders = batch.joinToString(",") { "?" }
                val batchArgs = batch.toTypedArray()
                db.rawQuery(
                    "SELECT DISTINCT cluster_id, engine_id, model_version FROM faces WHERE media_uri IN ($placeholders)",
                    batchArgs
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val cId = if (cursor.isNull(0)) null else cursor.getString(0)
                        val engId = if (cursor.isNull(1)) null else cursor.getString(1)
                        val mv = if (cursor.isNull(2)) null else cursor.getString(2)
                        if (!engId.isNullOrBlank()) affectedEngines += engId
                        if (!cId.isNullOrBlank() && !engId.isNullOrBlank() && !mv.isNullOrBlank()) {
                            affectedClusters += AffectedClusterKey(cId, engId, mv)
                        }
                    }
                }
                db.delete("faces", "media_uri IN ($placeholders)", batchArgs)
                db.delete("indexed_media", "media_uri IN ($placeholders)", batchArgs)
                db.delete("review_suggestions", "media_uri IN ($placeholders)", batchArgs)
                db.delete("face_metrics_v2", "media_uri IN ($placeholders)", batchArgs)
                db.delete("pet_detections", "media_uri IN ($placeholders)", batchArgs)
                db.delete("video_face_tracks", "media_uri IN ($placeholders)", batchArgs)
                db.delete("dismissed_face_boxes", "media_uri IN ($placeholders)", batchArgs)
                db.update("people", clearCover, "cover_media_uri IN ($placeholders)", batchArgs)
            }
            reconcileAfterFaceDeletion(db, affectedClusters, affectedEngines)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        for (uri in uniqueUris) {
            runCatching { FaceThumbnailHelper.invalidate(uri, appContext) }
        }
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    fun compareEnginesOnMedia(
        mediaUri: String,
        engineA: String = BuffaloLFaceEngine.ENGINE_ID,
        engineB: String = EnteFaceConstants.ENGINE_ID,
        iouThreshold: Float = 0.40f,
        context: Context? = null
    ): EngineComparisonResult {
        fun loadFaces(eng: String): List<EngineComparisonFace> {
            val list = mutableListOf<EngineComparisonFace>()
            readableDatabase.rawQuery(
                """SELECT face_index, box_left, box_top, box_right, box_bottom, detection_confidence, quality_score
                   FROM faces WHERE media_uri=? AND engine_id=? ORDER BY face_index""",
                arrayOf(mediaUri, eng)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    list.add(
                        EngineComparisonFace(
                            faceIndex = cursor.getInt(0),
                            bounds = RectF(cursor.getFloat(1), cursor.getFloat(2), cursor.getFloat(3), cursor.getFloat(4)),
                            confidence = cursor.getFloat(5),
                            quality = cursor.getFloat(6)
                        )
                    )
                }
            }
            return list
        }

        var facesA = loadFaces(engineA)
        var facesB = loadFaces(engineB)

        // If stored detections are missing for one or both engines, and context is available, run on-demand inference
        if ((facesA.isEmpty() || facesB.isEmpty()) && context != null && mediaUri.isNotBlank()) {
            val factoryA = FaceEngineRegistry.getFactory(engineA)
            val factoryB = FaceEngineRegistry.getFactory(engineB)
            if (factoryA?.isInstalled(context) == true && factoryB?.isInstalled(context) == true) {
                runCatching {
                    val uri = Uri.parse(mediaUri)
                    if (facesA.isEmpty()) {
                        factoryA.create(context, FaceRecognitionSettings.detectionConfidence(context, engineA)).use { eng ->
                            facesA = eng.embed(uri).map {
                                EngineComparisonFace(it.faceIndex, it.bounds, it.score, it.quality)
                            }
                        }
                    }
                    if (facesB.isEmpty()) {
                        factoryB.create(context, FaceRecognitionSettings.detectionConfidence(context, engineB)).use { eng ->
                            facesB = eng.embed(uri).map {
                                EngineComparisonFace(it.faceIndex, it.bounds, it.score, it.quality)
                            }
                        }
                    }
                }
            }
        }

        // Calculate overlap count using IoU >= iouThreshold
        var matches = 0
        val matchedB = mutableSetOf<Int>()
        for (a in facesA) {
            for (b in facesB) {
                if (b.faceIndex in matchedB) continue
                if (calculateIoU(a.bounds, b.bounds) >= iouThreshold) {
                    matches++
                    matchedB.add(b.faceIndex)
                    break
                }
            }
        }

        return EngineComparisonResult(
            mediaUri = mediaUri,
            engineA = engineA,
            facesA = facesA,
            engineB = engineB,
            facesB = facesB,
            matchingFaceCount = matches
        )
    }

    private fun calculateIoU(a: RectF, b: RectF): Float {
        val interLeft = maxOf(a.left, b.left)
        val interTop = maxOf(a.top, b.top)
        val interRight = minOf(a.right, b.right)
        val interBottom = minOf(a.bottom, b.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return 0f
        val interArea = (interRight - interLeft) * (interBottom - interTop)
        val areaA = (a.right - a.left) * (a.bottom - a.top)
        val areaB = (b.right - b.left) * (b.bottom - b.top)
        val unionArea = areaA + areaB - interArea
        return if (unionArea > 0f) interArea / unionArea else 0f
    }

    // --- Review Suggestions ---

    fun getPendingSuggestions(engineId: String = BuffaloLFaceEngine.ENGINE_ID): List<ReviewSuggestion> {
        val result = mutableListOf<ReviewSuggestion>()
        readableDatabase.rawQuery(
            """SELECT s.id, s.face_id, s.media_uri, s.face_index, s.suggested_person_id,
                      COALESCE(p.name, 'Person'), s.distance, s.engine_id
               FROM review_suggestions s
               JOIN people p ON s.suggested_person_id = p.id AND p.engine_id = s.engine_id
               JOIN faces f ON f.media_uri = s.media_uri AND f.face_index = s.face_index AND f.engine_id = s.engine_id
               WHERE s.status = 'pending'
                 AND s.engine_id = ?
                 AND COALESCE(p.is_hidden, 0) = 0
                 AND COALESCE(p.allow_recognition, 1) = 1
                 AND COALESCE(f.person_id, '') != s.suggested_person_id
               ORDER BY s.distance ASC LIMIT 50""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += ReviewSuggestion(
                    id = cursor.getString(0),
                    faceId = cursor.getString(1),
                    mediaUri = cursor.getString(2),
                    faceIndex = cursor.getInt(3),
                    suggestedPersonId = cursor.getString(4),
                    suggestedPersonName = cursor.getString(5),
                    distance = cursor.getFloat(6),
                    engineId = cursor.getString(7)
                )
            }
        }
        return result
    }

    @Synchronized
    fun acceptSuggestion(suggestionId: String): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            var faceId: String? = null
            var mediaUri: String? = null
            var faceIndex = 0
            var suggestedPersonId: String? = null
            var engineId = BuffaloLFaceEngine.ENGINE_ID

            db.rawQuery(
                "SELECT face_id, media_uri, face_index, suggested_person_id, engine_id FROM review_suggestions WHERE id=?",
                arrayOf(suggestionId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    faceId = cursor.getString(0)
                    mediaUri = if (cursor.isNull(1)) null else cursor.getString(1)
                    faceIndex = cursor.getInt(2)
                    suggestedPersonId = cursor.getString(3)
                    engineId = cursor.getString(4)
                }
            }

            val fId = faceId
            val pId = suggestedPersonId
            if (fId == null || pId == null) return false

            val uri = mediaUri?.takeIf { it.isNotBlank() } ?: run {
                val parts = fId.split("#")
                if (parts.size >= 3) parts[1] else parts[0]
            }
            val index = if (!mediaUri.isNullOrBlank()) faceIndex else run {
                val parts = fId.split("#")
                if (parts.size >= 3) parts[2].toIntOrNull() ?: 0 else parts.getOrNull(1)?.toIntOrNull() ?: 0
            }

            var oldClusterId: String? = null
            var embBlob: ByteArray? = null
            var modelVersion = BuffaloLFaceEngine.MODEL_VERSION
            var dim = BuffaloLFaceEngine.EMBEDDING_DIMENSION
            db.rawQuery(
                "SELECT cluster_id, embedding, model_version, embedding_dim FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(uri, index.toString(), engineId)
            ).use { c ->
                if (!c.moveToFirst()) return false
                oldClusterId = if (c.isNull(0)) null else c.getString(0)
                embBlob = c.getBlob(1)
                modelVersion = c.getString(2).orEmpty().ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                dim = c.getInt(3).takeIf { it > 0 } ?: BuffaloLFaceEngine.EMBEDDING_DIMENSION
            }

            val now = System.currentTimeMillis()
            var targetClusterId: String? = null
            var targetModelVersion = modelVersion
            db.rawQuery(
                "SELECT id, model_version FROM clusters WHERE person_id=? AND engine_id=? ORDER BY face_count DESC LIMIT 1",
                arrayOf(pId, engineId)
            ).use { c ->
                if (c.moveToFirst()) {
                    targetClusterId = c.getString(0)
                    targetModelVersion = c.getString(1).orEmpty().ifBlank { modelVersion }
                }
            }
            if (targetClusterId == null) {
                val createdId = UUID.randomUUID().toString()
                val clusterVals = ContentValues().apply {
                    put("id", createdId)
                    put("person_id", pId)
                    put("display_name", getPersonName(db, pId))
                    put("centroid", embBlob ?: ByteArray(0))
                    put("embedding_dim", dim)
                    put("engine_id", engineId)
                    put("model_version", modelVersion)
                    put("face_count", 0)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertOrThrow("clusters", null, clusterVals)
                targetClusterId = createdId
                targetModelVersion = modelVersion
            }

            val vals = ContentValues().apply {
                put("person_id", pId)
                put("cluster_id", targetClusterId)
            }
            db.update("faces", vals, "media_uri=? AND face_index=? AND engine_id=?", arrayOf(uri, index.toString(), engineId))
            syncVideoFaceTrack(db, engineId, uri, index, pId, targetClusterId)
            recordFeedback(db, "ASSIGN_FACE_TO_PERSON", fId, pId, engineId = engineId)

            val acceptedVal = ContentValues().apply { put("status", "accepted") }
            db.update("review_suggestions", acceptedVal, "id=?", arrayOf(suggestionId))
            val rejectedVal = ContentValues().apply { put("status", "rejected") }
            db.update(
                "review_suggestions",
                rejectedVal,
                "media_uri=? AND face_index=? AND engine_id=? AND id!=? AND status='pending'",
                arrayOf(uri, index.toString(), engineId, suggestionId)
            )

            targetClusterId?.let { recomputeCentroid(db, it, engineId, targetModelVersion) }
            val prevCluster = oldClusterId
            if (!prevCluster.isNullOrBlank() && prevCluster != targetClusterId) {
                recomputeCentroid(db, prevCluster, engineId, modelVersion)
            }
            pruneEmptyAutoPeople(db, engineId)

            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    @Synchronized
    fun rejectSuggestion(suggestionId: String): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            var faceId: String? = null
            var suggestedPersonId: String? = null
            var engineId = BuffaloLFaceEngine.ENGINE_ID

            db.rawQuery(
                "SELECT face_id, suggested_person_id, engine_id FROM review_suggestions WHERE id=?",
                arrayOf(suggestionId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    faceId = cursor.getString(0)
                    suggestedPersonId = cursor.getString(1)
                    engineId = cursor.getString(2)
                }
            }

            val fId = faceId
            val pId = suggestedPersonId
            if (fId != null && pId != null) {
                recordFeedback(db, "REJECTED_MATCH", fId, pId, engineId = engineId)
            }

            val statusVal = ContentValues().apply { put("status", "rejected") }
            db.update("review_suggestions", statusVal, "id=?", arrayOf(suggestionId))

            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    // --- Safe, Non-Destructive Reclustering (Engine-Isolated) ---

    fun reclusterAllSafely(
        maxDistance: Float = 0.60f,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        modelVersion: String = BuffaloLFaceEngine.MODEL_VERSION
    ): Int = FaceProcessingCoordinator.withProcessing(
        operationId = "reclusterAllSafely_${System.nanoTime()}",
        type = FaceProcessingOperation.GROUPING,
        engineId = engineId,
        description = "Reclustering all faces"
    ) {
        data class FaceEntry(
            val mediaUri: String,
            val faceIndex: Int,
            val faceId: String,
            val personId: String?,
            val clusterId: String?,
            val embedding: FloatArray,
            val bounds: RectF,
            val confidence: Float,
            val quality: Float
        )

        class TempCluster(
            var id: String,
            var personId: String,
            val centroidSum: FloatArray,
            var centroid: FloatArray,
            val faces: MutableList<FaceEntry>,
            val mediaUris: HashSet<String> = HashSet(),
            val captureTimesMillis: MutableList<Long> = mutableListOf(),
            val locations: MutableList<Pair<Double, Double>> = mutableListOf()
        )

        data class PendingReviewCandidate(
            val face: FaceEntry,
            val targetCluster: TempCluster,
            val distance: Float
        )

        // Phase 1: Read snapshot outside any write transaction so WAL readers and UI stay responsive.
        val readDb = readableDatabase
        val engineFaces = mutableListOf<FaceEntry>()
        readDb.rawQuery(
            """SELECT media_uri, face_index, face_id, person_id, cluster_id, embedding,
                      box_left, box_top, box_right, box_bottom, detection_confidence, quality_score
               FROM faces
               WHERE engine_id=? AND model_version=?""",
            arrayOf(engineId, modelVersion)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val mediaUri = cursor.getString(0)
                val faceIndex = cursor.getInt(1)
                val faceId = cursor.getString(2) ?: "${engineId}#${mediaUri}#${faceIndex}"
                val personId = if (cursor.isNull(3)) null else cursor.getString(3)
                val clusterId = if (cursor.isNull(4)) null else cursor.getString(4)
                val emb = bytesToFloats(cursor.getBlob(5))
                val bounds = RectF(cursor.getFloat(6), cursor.getFloat(7), cursor.getFloat(8), cursor.getFloat(9))
                val conf = cursor.getFloat(10)
                val qual = cursor.getFloat(11)
                engineFaces += FaceEntry(mediaUri, faceIndex, faceId, personId, clusterId, emb, bounds, conf, qual)
            }
        }

        if (engineFaces.isEmpty()) {
            synchronized(this) {
                val db = writableDatabase
                db.beginTransactionNonExclusive()
                try {
                    db.delete("review_suggestions", "engine_id=? AND status='pending'", arrayOf(engineId))
                    pruneEmptyAutoPeople(db, engineId)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                clearPeopleMemoryCache()
                FaceStoreEvents.notifyAllUpdated()
            }
            return@withProcessing 0
        }

        val lockedFaceIds = mutableSetOf<String>()
        val lockedPersonIds = mutableSetOf<String>()
        val exclusions = mutableMapOf<String, MutableSet<String>>()

        readDb.rawQuery(
            "SELECT source_id, target_id, feedback_type FROM face_feedback WHERE engine_id=?",
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val src = cursor.getString(0)
                val tgt = cursor.getString(1)
                val type = cursor.getString(2)
                when (type) {
                    "ASSIGN_FACE_TO_PERSON" -> {
                        lockedFaceIds.add(src)
                        if (tgt.isNotBlank()) lockedPersonIds.add(tgt)
                    }
                    "REMOVE_FACE_FROM_PERSON" -> {
                        lockedFaceIds.add(src)
                        if (tgt.isNotBlank()) {
                            lockedPersonIds.add(tgt)
                            exclusions.getOrPut(src) { mutableSetOf() }.add(tgt)
                        }
                    }
                    "REJECTED_MATCH" -> {
                        if (tgt.isNotBlank()) {
                            exclusions.getOrPut(src) { mutableSetOf() }.add(tgt)
                        }
                    }
                    "MERGE_PEOPLE" -> {
                        if (src.isNotBlank()) lockedPersonIds.add(src)
                        if (tgt.isNotBlank()) lockedPersonIds.add(tgt)
                    }
                    "SPLIT_CLUSTER" -> {
                        if (tgt.isNotBlank()) lockedPersonIds.add(tgt)
                    }
                }
            }
        }

        val preservedPeopleRecords = mutableMapOf<String, RestorablePersonRecord>()
        val recognitionDisabledPeople = mutableSetOf<String>()
        val petPeopleIds = mutableSetOf<String>()
        readDb.rawQuery(
            """SELECT id, name, cover_face_id, cover_media_uri, cover_face_index, is_hidden,
                      COALESCE(is_pinned, 0), COALESCE(is_me, 0), COALESCE(is_pet, 0),
                      COALESCE(entity_type, 'human'), COALESCE(pet_species, ''),
                      COALESCE(auto_detected_pet, 0), COALESCE(pet_confidence, 0.0),
                      COALESCE(show_less, 0), COALESCE(allow_recognition, 1),
                      COALESCE(allow_memories, 1), COALESCE(allow_search, 1),
                      COALESCE(relationship, ''), COALESCE(aliases, ''), COALESCE(birthday, ''),
                      engine_id, created_at
               FROM people WHERE engine_id=?""".trimIndent(),
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1).orEmpty()
                val rec = RestorablePersonRecord(
                    id = id,
                    name = name,
                    coverFaceId = if (cursor.isNull(2)) null else cursor.getString(2),
                    coverMediaUri = if (cursor.isNull(3)) null else cursor.getString(3),
                    coverFaceIndex = if (cursor.isNull(4)) null else cursor.getInt(4),
                    isHidden = cursor.getInt(5) == 1,
                    isPinned = cursor.getInt(6) == 1,
                    isMe = cursor.getInt(7) == 1,
                    isPet = cursor.getInt(8) == 1,
                    entityType = cursor.getString(9).orEmpty().ifBlank { "human" },
                    petSpecies = cursor.getString(10).orEmpty(),
                    isAutoDetectedPet = cursor.getInt(11) == 1,
                    petConfidence = cursor.getFloat(12),
                    showLess = cursor.getInt(13) == 1,
                    allowRecognition = cursor.getInt(14) == 1,
                    allowMemories = cursor.getInt(15) == 1,
                    allowSearch = cursor.getInt(16) == 1,
                    relationship = cursor.getString(17).orEmpty(),
                    aliases = cursor.getString(18).orEmpty(),
                    birthday = cursor.getString(19).orEmpty(),
                    engineId = cursor.getString(20).orEmpty(),
                    createdAt = cursor.getLong(21)
                )
                preservedPeopleRecords[id] = rec
                if (name.isNotBlank() && !name.equals("Unknown", ignoreCase = true)) {
                    lockedPersonIds.add(id)
                }
                if (rec.isHidden || !rec.allowRecognition || rec.entityType == "pet") {
                    lockedPersonIds.add(id)
                }
                if (!rec.allowRecognition) recognitionDisabledPeople.add(id)
                if (rec.entityType == "pet") petPeopleIds.add(id)
            }
        }
        val mediaContextsByUri = loadMediaRecognitionContexts(readDb, engineId)

        // Phase 2: Pure in-memory clustering with O(D) incremental centroids and zero DB locks.
        fun addContextToCluster(cluster: TempCluster, mediaUri: String) {
            if (cluster.mediaUris.add(mediaUri)) {
                val ctx = mediaContextsByUri[mediaUri] ?: return
                if (ctx.captureTimeMillis > 0L) cluster.captureTimesMillis.add(ctx.captureTimeMillis)
                if (ctx.hasValidLocation) cluster.locations.add(ctx.latitude!! to ctx.longitude!!)
            }
        }

        val tempClusters = mutableListOf<TempCluster>()
        val pendingReviewCandidates = mutableListOf<PendingReviewCandidate>()

        val (lockedOrNamedFaces, fluidFaces) = engineFaces.partition {
            it.faceId in lockedFaceIds || (it.personId != null && it.personId in lockedPersonIds)
        }

        val groupedByPerson = lockedOrNamedFaces.groupBy { it.personId ?: UUID.randomUUID().toString() }
        for ((personId, faces) in groupedByPerson) {
            val clusterId = UUID.randomUUID().toString()
            val dim = faces.first().embedding.size
            val centroidSum = FloatArray(dim)
            faces.forEach { f ->
                val norm = normalize(f.embedding)
                for (i in 0 until dim) centroidSum[i] += norm[i]
            }
            val centroid = normalize(centroidSum)
            val cluster = TempCluster(clusterId, personId, centroidSum, centroid, faces.toMutableList())
            for (f in faces) addContextToCluster(cluster, f.mediaUri)
            tempClusters.add(cluster)
        }

        val visualCeiling = maxDistance + RecognitionContextScorer.MAX_VISUAL_SLACK
        for (face in fluidFaces) {
            val normVec = normalize(face.embedding)
            val excludedForFace = exclusions[face.faceId] ?: emptySet()
            val obsCtx = mediaContextsByUri[face.mediaUri]

            var best: TempCluster? = null
            var bestDist = Float.POSITIVE_INFINITY
            var secondBestDist = Float.POSITIVE_INFINITY

            for (c in tempClusters) {
                if (c.personId in recognitionDisabledPeople || c.personId in petPeopleIds) continue
                if (c.personId in excludedForFace) continue
                if (obsCtx != null && !obsCtx.isVideo && obsCtx.mediaUri in c.mediaUris) continue

                val rawDist = cosineDistance(normVec, c.centroid)
                val dist = if (obsCtx != null && rawDist <= visualCeiling) {
                    val candCtx = CandidateClusterContext(
                        personId = c.personId,
                        captureTimesMillis = c.captureTimesMillis,
                        locations = c.locations,
                        mediaUris = c.mediaUris
                    )
                    val eval = RecognitionContextScorer.evaluate(rawDist, maxDistance, obsCtx, candCtx)
                    if (eval.sameMediaConflict) continue
                    eval.adjustedDistance
                } else {
                    rawDist
                }
                if (dist < bestDist) {
                    secondBestDist = bestDist
                    bestDist = dist
                    best = c
                } else if (dist < secondBestDist) {
                    secondBestDist = dist
                }
            }

            val effThresh = if (face.quality < 0.40f) maxDistance * 0.85f else maxDistance
            val isMatch = best != null && bestDist <= effThresh
            val isAmbiguous = isMatch && (secondBestDist - bestDist < 0.05f) && bestDist > (effThresh * 0.8f)

            if (best != null && isMatch && !isAmbiguous) {
                best.faces.add(face)
                addContextToCluster(best, face.mediaUri)
                if (best.centroidSum.size == normVec.size) {
                    for (i in normVec.indices) best.centroidSum[i] += normVec[i]
                    best.centroid = normalize(best.centroidSum)
                }
            } else {
                val newClusterId = UUID.randomUUID().toString()
                val newPersonId = UUID.randomUUID().toString()
                val created = TempCluster(
                    id = newClusterId,
                    personId = newPersonId,
                    centroidSum = normVec.copyOf(),
                    centroid = normVec.copyOf(),
                    faces = mutableListOf(face)
                )
                addContextToCluster(created, face.mediaUri)
                tempClusters.add(created)

                if (best != null && bestDist <= maxDistance * 1.15f) {
                    pendingReviewCandidates += PendingReviewCandidate(face, best, bestDist)
                }
            }
        }

        // Keep prior IDs for unchanged unnamed groups, but don't recycle a locked identity.
        val usedPersonIds = mutableSetOf<String>()
        val usedClusterIds = mutableSetOf<String>()
        for (cluster in tempClusters) {
            if (cluster.personId !in lockedPersonIds) {
                val priorId = cluster.faces.mapNotNull { it.personId }.groupingBy { it }.eachCount().entries
                    .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .firstOrNull { it.key !in lockedPersonIds && it.key !in usedPersonIds }?.key
                if (priorId != null) cluster.personId = priorId
            }
            if (!usedPersonIds.add(cluster.personId)) {
                cluster.personId = UUID.randomUUID().toString()
                usedPersonIds.add(cluster.personId)
            }
            val priorCluster = cluster.faces.mapNotNull { it.clusterId }.groupingBy { it }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .firstOrNull { it.key !in usedClusterIds }?.key
            if (priorCluster != null) cluster.id = priorCluster
            if (!usedClusterIds.add(cluster.id)) {
                cluster.id = UUID.randomUUID().toString()
                usedClusterIds.add(cluster.id)
            }
        }

        // Resolve review suggestions AFTER ID-preservation so suggested_person_id always points
        // to a valid persisted person row, deduplicating by (faceId, personId).
        val assignedPersonByFaceId = HashMap<String, String>(engineFaces.size)
        for (c in tempClusters) {
            for (f in c.faces) assignedPersonByFaceId[f.faceId] = c.personId
        }
        val resolvedSuggestions = LinkedHashMap<String, Triple<FaceEntry, String, Float>>()
        for (cand in pendingReviewCandidates) {
            val targetPersonId = cand.targetCluster.personId
            if (targetPersonId in recognitionDisabledPeople || targetPersonId in petPeopleIds) continue
            if (targetPersonId in (exclusions[cand.face.faceId] ?: emptySet())) continue
            if (assignedPersonByFaceId[cand.face.faceId] == targetPersonId) continue
            val dedupKey = "${cand.face.faceId}|$targetPersonId"
            val existing = resolvedSuggestions[dedupKey]
            if (existing == null || cand.distance < existing.third) {
                resolvedSuggestions[dedupKey] = Triple(cand.face, targetPersonId, cand.distance)
            }
        }

        // Phase 3: Short, non-exclusive atomic write commit using compiled SQLiteStatements.
        synchronized(this) {
            val db = writableDatabase
            val now = System.currentTimeMillis()
            val dim = engineFaces.first().embedding.size
            db.beginTransactionNonExclusive()
            try {
                db.delete("clusters", "engine_id=? AND model_version=?", arrayOf(engineId, modelVersion))

                val updatePersonStmt = db.compileStatement(
                    """UPDATE people SET
                           name=?, cover_face_id=?, cover_media_uri=?, cover_face_index=?, is_hidden=?,
                           is_pinned=?, is_me=?, is_pet=?, entity_type=?, pet_species=?, auto_detected_pet=?,
                           pet_confidence=?, show_less=?, allow_recognition=?, allow_memories=?, allow_search=?,
                           relationship=?, aliases=?, birthday=?, engine_id=?, created_at=?, updated_at=?
                       WHERE id=?""".trimIndent()
                )
                val insertPersonStmt = db.compileStatement(
                    """INSERT OR IGNORE INTO people (
                           id, name, cover_face_id, cover_media_uri, cover_face_index, is_hidden,
                           is_pinned, is_me, is_pet, entity_type, pet_species, auto_detected_pet,
                           pet_confidence, show_less, allow_recognition, allow_memories, allow_search,
                           relationship, aliases, birthday, engine_id, created_at, updated_at
                       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent()
                )
                val insertClusterStmt = db.compileStatement(
                    """INSERT INTO clusters (
                           id, person_id, display_name, centroid, face_count, embedding_dim,
                           engine_id, model_version, representative_face_id, created_at, updated_at
                       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent()
                )
                val updateFaceStmt = db.compileStatement(
                    "UPDATE faces SET cluster_id=?, person_id=? WHERE media_uri=? AND face_index=? AND engine_id=?"
                )
                val insertSuggestionStmt = db.compileStatement(
                    """INSERT OR REPLACE INTO review_suggestions (
                           id, face_id, media_uri, face_index, engine_id, suggested_person_id,
                           distance, status, created_at
                       ) VALUES (?, ?, ?, ?, ?, ?, ?, 'pending', ?)""".trimIndent()
                )

                try {
                    for (c in tempClusters) {
                        val rec = preservedPeopleRecords[c.personId]
                        val existingName = rec?.name.orEmpty()
                        val existingCover = rec?.coverMediaUri ?: c.faces.firstOrNull()?.mediaUri

                        updatePersonStmt.clearBindings()
                        updatePersonStmt.bindString(1, existingName)
                        if (rec?.coverFaceId != null) updatePersonStmt.bindString(2, rec.coverFaceId) else updatePersonStmt.bindNull(2)
                        if (existingCover != null) updatePersonStmt.bindString(3, existingCover) else updatePersonStmt.bindNull(3)
                        if (rec?.coverFaceIndex != null) updatePersonStmt.bindLong(4, rec.coverFaceIndex.toLong()) else updatePersonStmt.bindNull(4)
                        updatePersonStmt.bindLong(5, if (rec?.isHidden == true) 1L else 0L)
                        updatePersonStmt.bindLong(6, if (rec?.isPinned == true) 1L else 0L)
                        updatePersonStmt.bindLong(7, if (rec?.isMe == true) 1L else 0L)
                        updatePersonStmt.bindLong(8, if (rec?.isPet == true) 1L else 0L)
                        updatePersonStmt.bindString(9, rec?.entityType ?: "human")
                        updatePersonStmt.bindString(10, rec?.petSpecies.orEmpty())
                        updatePersonStmt.bindLong(11, if (rec?.isAutoDetectedPet == true) 1L else 0L)
                        updatePersonStmt.bindDouble(12, (rec?.petConfidence ?: 0f).toDouble())
                        updatePersonStmt.bindLong(13, if (rec?.showLess == true) 1L else 0L)
                        updatePersonStmt.bindLong(14, if (rec?.allowRecognition != false) 1L else 0L)
                        updatePersonStmt.bindLong(15, if (rec?.allowMemories != false) 1L else 0L)
                        updatePersonStmt.bindLong(16, if (rec?.allowSearch != false) 1L else 0L)
                        updatePersonStmt.bindString(17, rec?.relationship.orEmpty())
                        updatePersonStmt.bindString(18, rec?.aliases.orEmpty())
                        updatePersonStmt.bindString(19, rec?.birthday.orEmpty())
                        updatePersonStmt.bindString(20, engineId)
                        updatePersonStmt.bindLong(21, rec?.createdAt ?: now)
                        updatePersonStmt.bindLong(22, now)
                        updatePersonStmt.bindString(23, c.personId)
                        if (updatePersonStmt.executeUpdateDelete() == 0) {
                            insertPersonStmt.clearBindings()
                            insertPersonStmt.bindString(1, c.personId)
                            insertPersonStmt.bindString(2, existingName)
                            if (rec?.coverFaceId != null) insertPersonStmt.bindString(3, rec.coverFaceId) else insertPersonStmt.bindNull(3)
                            if (existingCover != null) insertPersonStmt.bindString(4, existingCover) else insertPersonStmt.bindNull(4)
                            if (rec?.coverFaceIndex != null) insertPersonStmt.bindLong(5, rec.coverFaceIndex.toLong()) else insertPersonStmt.bindNull(5)
                            insertPersonStmt.bindLong(6, if (rec?.isHidden == true) 1L else 0L)
                            insertPersonStmt.bindLong(7, if (rec?.isPinned == true) 1L else 0L)
                            insertPersonStmt.bindLong(8, if (rec?.isMe == true) 1L else 0L)
                            insertPersonStmt.bindLong(9, if (rec?.isPet == true) 1L else 0L)
                            insertPersonStmt.bindString(10, rec?.entityType ?: "human")
                            insertPersonStmt.bindString(11, rec?.petSpecies.orEmpty())
                            insertPersonStmt.bindLong(12, if (rec?.isAutoDetectedPet == true) 1L else 0L)
                            insertPersonStmt.bindDouble(13, (rec?.petConfidence ?: 0f).toDouble())
                            insertPersonStmt.bindLong(14, if (rec?.showLess == true) 1L else 0L)
                            insertPersonStmt.bindLong(15, if (rec?.allowRecognition != false) 1L else 0L)
                            insertPersonStmt.bindLong(16, if (rec?.allowMemories != false) 1L else 0L)
                            insertPersonStmt.bindLong(17, if (rec?.allowSearch != false) 1L else 0L)
                            insertPersonStmt.bindString(18, rec?.relationship.orEmpty())
                            insertPersonStmt.bindString(19, rec?.aliases.orEmpty())
                            insertPersonStmt.bindString(20, rec?.birthday.orEmpty())
                            insertPersonStmt.bindString(21, engineId)
                            insertPersonStmt.bindLong(22, rec?.createdAt ?: now)
                            insertPersonStmt.bindLong(23, now)
                            insertPersonStmt.executeInsert()
                        }

                        insertClusterStmt.clearBindings()
                        insertClusterStmt.bindString(1, c.id)
                        insertClusterStmt.bindString(2, c.personId)
                        insertClusterStmt.bindString(3, existingName)
                        insertClusterStmt.bindBlob(4, floatsToBytes(c.centroid))
                        insertClusterStmt.bindLong(5, c.faces.size.toLong())
                        insertClusterStmt.bindLong(6, dim.toLong())
                        insertClusterStmt.bindString(7, engineId)
                        insertClusterStmt.bindString(8, modelVersion)
                        val repFaceId = c.faces.firstOrNull()?.faceId
                        if (repFaceId != null) insertClusterStmt.bindString(9, repFaceId) else insertClusterStmt.bindNull(9)
                        insertClusterStmt.bindLong(10, now)
                        insertClusterStmt.bindLong(11, now)
                        insertClusterStmt.executeInsert()

                        for (f in c.faces) {
                            updateFaceStmt.clearBindings()
                            updateFaceStmt.bindString(1, c.id)
                            updateFaceStmt.bindString(2, c.personId)
                            updateFaceStmt.bindString(3, f.mediaUri)
                            updateFaceStmt.bindLong(4, f.faceIndex.toLong())
                            updateFaceStmt.bindString(5, engineId)
                            updateFaceStmt.executeUpdateDelete()
                        }
                    }

                    db.execSQL(
                        """UPDATE video_face_tracks
                           SET person_id = (SELECT f.person_id FROM faces f
                                            WHERE f.media_uri = video_face_tracks.media_uri
                                              AND f.face_index = video_face_tracks.track_index
                                              AND f.engine_id = video_face_tracks.engine_id),
                               cluster_id = (SELECT f.cluster_id FROM faces f
                                             WHERE f.media_uri = video_face_tracks.media_uri
                                               AND f.face_index = video_face_tracks.track_index
                                               AND f.engine_id = video_face_tracks.engine_id)
                           WHERE engine_id = ?""".trimIndent(),
                        arrayOf(engineId)
                    )

                    db.delete("review_suggestions", "engine_id=? AND status='pending'", arrayOf(engineId))
                    for ((face, targetPersonId, dist) in resolvedSuggestions.values) {
                        insertSuggestionStmt.clearBindings()
                        insertSuggestionStmt.bindString(1, UUID.randomUUID().toString())
                        insertSuggestionStmt.bindString(2, face.faceId)
                        insertSuggestionStmt.bindString(3, face.mediaUri)
                        insertSuggestionStmt.bindLong(4, face.faceIndex.toLong())
                        insertSuggestionStmt.bindString(5, engineId)
                        insertSuggestionStmt.bindString(6, targetPersonId)
                        insertSuggestionStmt.bindDouble(7, dist.toDouble())
                        insertSuggestionStmt.bindLong(8, now)
                        insertSuggestionStmt.executeInsert()
                    }
                    pruneEmptyAutoPeople(db, engineId)
                    db.setTransactionSuccessful()
                } finally {
                    updatePersonStmt.close()
                    insertPersonStmt.close()
                    insertClusterStmt.close()
                    updateFaceStmt.close()
                    insertSuggestionStmt.close()
                }
            } finally {
                db.endTransaction()
                clearPeopleMemoryCache()
                FaceStoreEvents.notifyAllUpdated()
            }
        }
        tempClusters.size
    }

    @Synchronized
    fun reclusterAll(maxDistance: Float = 0.60f): Int = reclusterAllSafely(maxDistance)

    @Synchronized
    fun resetClustersOnly(engineId: String = BuffaloLFaceEngine.ENGINE_ID) = FaceProcessingCoordinator.withProcessing(
        operationId = "resetClustersOnly_${System.nanoTime()}",
        type = FaceProcessingOperation.FACE_DB_MUTATION,
        engineId = engineId,
        description = "Resetting face clusters"
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("clusters", "engine_id=?", arrayOf(engineId))
            val faceReset = ContentValues().apply {
                putNull("cluster_id")
                putNull("person_id")
            }
            db.update("faces", faceReset, "engine_id=?", arrayOf(engineId))
            db.delete("people", "engine_id=?", arrayOf(engineId))
            db.delete("face_feedback", "engine_id=?", arrayOf(engineId))
            db.delete("review_suggestions", "engine_id=?", arrayOf(engineId))
            db.delete("grouping_state", "engine_id=?", arrayOf(engineId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun clearAllFaceData() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("faces", null, null)
            db.delete("clusters", null, null)
            db.delete("people", null, null)
            db.delete("face_feedback", null, null)
            db.delete("review_suggestions", null, null)
            db.delete("indexed_media", null, null)
            db.delete("face_metrics_v2", null, null)
            db.delete("grouping_state", null, null)
            db.delete("dismissed_face_boxes", null, null)
            db.delete("pet_detections", null, null)
            db.delete("video_face_tracks", null, null)
            db.delete("correction_history", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        runCatching { FaceThumbnailHelper.clearDiskCache(appContext) }
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    // --- Internal Helpers ---

    private fun expectedEmbeddingDim(engineId: String): Int =
        if (engineId == EnteFaceConstants.ENGINE_ID) {
            EnteFaceConstants.EMBEDDING_DIMENSION
        } else {
            BuffaloLFaceEngine.EMBEDDING_DIMENSION
        }

    private fun vectorNorm(vector: FloatArray): Float {
        var sumSq = 0.0
        for (value in vector) sumSq += value.toDouble() * value.toDouble()
        return kotlin.math.sqrt(sumSq).toFloat()
    }

    private fun syncVideoFaceTrack(
        db: SQLiteDatabase,
        engineId: String,
        mediaUri: String,
        faceIndex: Int,
        personId: String?,
        clusterId: String?
    ) {
        val trackVals = ContentValues().apply {
            if (personId != null) put("person_id", personId) else putNull("person_id")
            if (clusterId != null) put("cluster_id", clusterId) else putNull("cluster_id")
        }
        db.update(
            "video_face_tracks",
            trackVals,
            "media_uri=? AND track_index=? AND engine_id=?",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        )
    }

    private fun updateCentroidIncremental(
        db: SQLiteDatabase,
        clusterId: String,
        newEmbedding: FloatArray,
        engineId: String,
        modelVersion: String
    ) {
        if (newEmbedding.isEmpty() || vectorNorm(newEmbedding) < 1e-6f) {
            recomputeCentroid(db, clusterId, engineId, modelVersion)
            return
        }
        var updated = false
        db.rawQuery("SELECT centroid, face_count FROM clusters WHERE id=?", arrayOf(clusterId)).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                val oldCentroid = bytesToFloats(cursor.getBlob(0))
                val oldCount = cursor.getInt(1)
                if (oldCount > 0 && oldCentroid.size == newEmbedding.size && vectorNorm(oldCentroid) >= 1e-6f) {
                    val newCount = oldCount + 1
                    val newCentroidRaw = FloatArray(newEmbedding.size)
                    for (i in newCentroidRaw.indices) {
                        newCentroidRaw[i] = oldCentroid[i] * oldCount + newEmbedding[i]
                    }
                    val updatedCentroid = normalize(newCentroidRaw)
                    val vals = ContentValues().apply {
                        put("centroid", floatsToBytes(updatedCentroid))
                        put("embedding_dim", updatedCentroid.size)
                        put("face_count", newCount)
                        put("updated_at", System.currentTimeMillis())
                    }
                    db.update("clusters", vals, "id=?", arrayOf(clusterId))
                    updated = true
                }
            }
        }
        if (!updated) {
            recomputeCentroid(db, clusterId, engineId, modelVersion)
        }
    }

    private fun recomputeCentroid(
        db: SQLiteDatabase,
        clusterId: String,
        engineId: String,
        modelVersion: String
    ) {
        val vectors = mutableListOf<FloatArray>()
        db.rawQuery(
            "SELECT embedding FROM faces WHERE cluster_id=? AND engine_id=? AND model_version=?",
            arrayOf(clusterId, engineId, modelVersion)
        ).use { cursor ->
            while (cursor.moveToNext()) vectors += bytesToFloats(cursor.getBlob(0))
        }

        if (vectors.isEmpty()) {
            db.delete("clusters", "id=?", arrayOf(clusterId))
            return
        }

        val validVectors = vectors.filter { it.isNotEmpty() && vectorNorm(it) >= 1e-6f }
        val centroid = if (validVectors.isNotEmpty()) {
            val dimensions = validVectors.first().size
            val mean = FloatArray(dimensions)
            validVectors.forEach { vector ->
                if (vector.size == dimensions) {
                    for (i in vector.indices) mean[i] += vector[i]
                }
            }
            normalize(mean)
        } else {
            val dimensions = vectors.firstOrNull { it.isNotEmpty() }?.size ?: expectedEmbeddingDim(engineId)
            FloatArray(dimensions)
        }
        val vals = ContentValues().apply {
            put("centroid", floatsToBytes(centroid))
            put("embedding_dim", centroid.size)
            put("face_count", vectors.size)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("clusters", vals, "id=?", arrayOf(clusterId))
    }

    private fun recordFeedback(
        db: SQLiteDatabase,
        type: String,
        sourceId: String,
        targetId: String,
        notes: String? = null,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) {
        val vals = ContentValues().apply {
            put("id", UUID.randomUUID().toString())
            put("feedback_type", type)
            put("source_id", sourceId)
            put("target_id", targetId)
            put("engine_id", engineId)
            put("notes", notes)
            put("created_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("face_feedback", null, vals, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun getPersonIdForCluster(clusterId: String): String? {
        return readableDatabase.rawQuery("SELECT person_id FROM clusters WHERE id=?", arrayOf(clusterId))
            .use { if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null }
    }

    fun getPersonName(personId: String): String {
        return getPersonName(readableDatabase, personId)
    }

    @Synchronized
    fun ensurePersonForFace(mediaUri: String, faceIndex: Int, engineId: String): String {
        if (FaceProcessingCoordinator.isBusy()) {
            val db = readableDatabase
            val existingPersonId = db.rawQuery(
                "SELECT person_id FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
                arrayOf(mediaUri, faceIndex.toString(), engineId)
            ).use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
            if (!existingPersonId.isNullOrBlank()) return existingPersonId
            return ""
        }
        val db = writableDatabase
        db.rawQuery(
            "SELECT person_id, cluster_id FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                val pId = if (!cursor.isNull(0)) cursor.getString(0) else null
                if (!pId.isNullOrBlank()) return pId
                val cId = if (!cursor.isNull(1)) cursor.getString(1) else null
                if (!cId.isNullOrBlank()) {
                    val clusterPerson = getPersonIdForCluster(cId)
                    if (!clusterPerson.isNullOrBlank()) {
                        db.execSQL(
                            "UPDATE faces SET person_id=? WHERE media_uri=? AND face_index=? AND engine_id=?",
                            arrayOf(clusterPerson, mediaUri, faceIndex.toString(), engineId)
                        )
                        return clusterPerson
                    }
                    val now = System.currentTimeMillis()
                    val pVals = ContentValues().apply {
                        put("id", cId)
                        put("name", "")
                        put("engine_id", engineId)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
                    db.execSQL(
                        "UPDATE faces SET person_id=? WHERE media_uri=? AND face_index=? AND engine_id=?",
                        arrayOf(cId, mediaUri, faceIndex.toString(), engineId)
                    )
                    db.execSQL("UPDATE clusters SET person_id=? WHERE id=? AND engine_id=?", arrayOf(cId, cId, engineId))
                    clearPeopleMemoryCache()
                    FaceStoreEvents.notifyAllUpdated()
                    return cId
                }
            }
        }
        val newPersonId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val pVals = ContentValues().apply {
            put("id", newPersonId)
            put("name", "")
            put("engine_id", engineId)
            put("created_at", now)
            put("updated_at", now)
        }
        db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
        val fVals = ContentValues().apply {
            put("person_id", newPersonId)
        }
        db.update(
            "faces",
            fVals,
            "media_uri=? AND face_index=? AND engine_id=?",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        )
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
        return newPersonId
    }

    /**
     * Dismisses a single false/incorrect face detection from the store.
     */
    @Synchronized
    fun dismissFace(
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Boolean = dismissFaces(listOf(mediaUri to faceIndex), engineId) > 0

    /**
     * Dismisses one or more false/incorrect face detections, records their boxes in
     * dismissed_face_boxes so re-indexing won't re-add them, and returns count dismissed.
     */
    @Synchronized
    fun dismissFaces(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Int = dismissFacesWithSnapshot(faces, engineId).size

    /**
     * Same as [dismissFaces], returning the full [StoredFace] snapshots so callers can offer Undo.
     */
    @Synchronized
    fun dismissFacesWithSnapshot(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<StoredFace> = dismissFacesWithHistoryId(faces, engineId).first

    /**
     * Same as [dismissFacesWithSnapshot], also returning the persisted `correction_history` ID
     * (if recorded) so UI Undo actions can revert through [undoCorrectionById].
     */
    @Synchronized
    fun dismissFacesWithHistoryId(
        faces: Collection<Pair<String, Int>>,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Pair<List<StoredFace>, String?> {
        if (faces.isEmpty()) return emptyList<StoredFace>() to null
        val db = writableDatabase
        val affectedClusters = mutableMapOf<String, String>()
        val affectedPeople = mutableSetOf<String>()
        val dismissedSnapshots = mutableListOf<StoredFace>()
        var historyId: String? = null
        val now = System.currentTimeMillis()

        db.beginTransaction()
        try {
            for ((mediaUri, faceIndex) in faces.distinct()) {
                var snapshot: StoredFace? = null
                db.rawQuery(
                    """SELECT cluster_id, embedding, person_id, box_left, box_top, box_right, box_bottom,
                              detection_confidence, quality_score, model_version
                       FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?""".trimIndent(),
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        snapshot = StoredFace(
                            mediaUri = mediaUri,
                            faceIndex = faceIndex,
                            clusterId = if (cursor.isNull(0)) "" else cursor.getString(0),
                            embedding = bytesToFloats(cursor.getBlob(1)),
                            personId = if (cursor.isNull(2)) null else cursor.getString(2),
                            boxLeft = cursor.getFloat(3),
                            boxTop = cursor.getFloat(4),
                            boxRight = cursor.getFloat(5),
                            boxBottom = cursor.getFloat(6),
                            confidence = cursor.getFloat(7),
                            quality = cursor.getFloat(8),
                            engineId = engineId,
                            modelVersion = if (cursor.isNull(9)) BuffaloLFaceEngine.MODEL_VERSION else cursor.getString(9)
                        )
                    }
                }

                val snap = snapshot ?: continue
                val deleted = db.delete(
                    "faces",
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(mediaUri, faceIndex.toString(), engineId)
                )
                if (deleted > 0) {
                    dismissedSnapshots += snap
                    db.delete(
                        "face_metrics_v2",
                        "media_uri=? AND face_index=? AND engine_id=?",
                        arrayOf(mediaUri, faceIndex.toString(), engineId)
                    )
                    db.delete(
                        "review_suggestions",
                        "media_uri=? AND face_index=? AND engine_id=?",
                        arrayOf(mediaUri, faceIndex.toString(), engineId)
                    )
                    if (snap.boxRight > snap.boxLeft && snap.boxBottom > snap.boxTop) {
                        val boxVals = ContentValues().apply {
                            put("id", UUID.randomUUID().toString())
                            put("media_uri", mediaUri)
                            put("engine_id", engineId)
                            put("box_left", snap.boxLeft)
                            put("box_top", snap.boxTop)
                            put("box_right", snap.boxRight)
                            put("box_bottom", snap.boxBottom)
                            put("created_at", now)
                        }
                        db.insertWithOnConflict("dismissed_face_boxes", null, boxVals, SQLiteDatabase.CONFLICT_REPLACE)
                    }
                    if (snap.clusterId.isNotBlank()) {
                        affectedClusters[snap.clusterId] = snap.modelVersion
                    }
                    if (!snap.personId.isNullOrBlank()) {
                        affectedPeople += snap.personId
                    }
                    recordFeedback(
                        db = db,
                        type = "DISMISS_FALSE_DETECTION",
                        sourceId = "$mediaUri#$faceIndex",
                        targetId = snap.clusterId,
                        notes = "dismissed_by_user",
                        engineId = engineId
                    )
                }
            }

            affectedClusters.forEach { (clusterId, modelVersion) ->
                recomputeCentroid(db, clusterId, engineId, modelVersion)
            }

            val removedPeople = mutableListOf<RestorablePersonRecord>()
            affectedPeople.forEach { personId ->
                val remaining = db.rawQuery(
                    "SELECT COUNT(*) FROM faces WHERE person_id=? AND engine_id=?",
                    arrayOf(personId, engineId)
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                val remainingPets = db.rawQuery(
                    "SELECT COUNT(*) FROM pet_detections WHERE person_id=? AND engine_id=?",
                    arrayOf(personId, engineId)
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                if (remaining == 0 && remainingPets == 0) {
                    val snapshot = readRestorablePersonRecord(db, personId)
                    if (db.delete("people", "id=?", arrayOf(personId)) > 0 && snapshot != null) {
                        removedPeople += snapshot
                    }
                }
            }

            if (dismissedSnapshots.isNotEmpty()) {
                val basePayload = CorrectionHistoryCodec.encodeDismissFacesPayload(
                    DismissFacesUndoPayload(engineId = engineId, dismissedFaces = dismissedSnapshots)
                )
                val payloadWithPeople = if (removedPeople.isNotEmpty()) {
                    JSONObject(basePayload).apply {
                        put("removedPeople", encodeRestorablePeopleArray(removedPeople))
                    }.toString()
                } else {
                    basePayload
                }
                val recordedId = recordCorrectionHistory(
                    db = db,
                    engineId = engineId,
                    actionType = CorrectionActionType.DISMISS_FACES,
                    summary = "Dismissed ${dismissedSnapshots.size} face${if (dismissedSnapshots.size == 1) "" else "s"}",
                    payloadJson = payloadWithPeople
                )
                if (payloadWithPeople.length <= 1_000_000) {
                    historyId = recordedId
                }
            }

            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (dismissedSnapshots.isNotEmpty()) {
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
        return dismissedSnapshots to historyId
    }

    /**
     * Restores previously dismissed faces (Undo Dismiss) and clears their dismissed_face_boxes entries.
     */
    @Synchronized
    fun restoreDismissedFaces(
        faces: List<StoredFace>,
        engineId: String? = null,
        removedPeople: List<RestorablePersonRecord> = emptyList()
    ): Int {
        if (faces.isEmpty()) return 0
        val db = writableDatabase
        val now = System.currentTimeMillis()
        var restored = 0
        val affectedClusters = mutableMapOf<String, Pair<String, String>>()

        db.beginTransaction()
        try {
            for (person in removedPeople) {
                upsertRestorablePerson(db, person, now)
            }
            for (face in faces) {
                val resolvedEngineId = engineId?.takeIf { it.isNotBlank() } ?: face.engineId
                val pId = face.personId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val cId = face.clusterId.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val pVals = ContentValues().apply {
                    put("id", pId)
                    put("name", "")
                    put("engine_id", resolvedEngineId)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)

                val personName = getPersonName(db, pId)
                val seedDim = if (face.embedding.isNotEmpty()) face.embedding.size else expectedEmbeddingDim(resolvedEngineId)
                val cVals = ContentValues().apply {
                    put("id", cId)
                    put("person_id", pId)
                    put("display_name", personName)
                    put("centroid", floatsToBytes(face.embedding))
                    put("embedding_dim", seedDim)
                    put("engine_id", resolvedEngineId)
                    put("model_version", face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION })
                    put("face_count", 1)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("clusters", null, cVals, SQLiteDatabase.CONFLICT_IGNORE)

                val fVals = ContentValues().apply {
                    put("media_uri", face.mediaUri)
                    put("face_index", face.faceIndex)
                    put("engine_id", resolvedEngineId)
                    put("face_id", "$resolvedEngineId#${face.mediaUri}#${face.faceIndex}")
                    put("cluster_id", cId)
                    put("person_id", pId)
                    put("embedding", floatsToBytes(face.embedding))
                    put("model_version", face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION })
                    put("embedding_dim", seedDim)
                    put("box_left", face.boxLeft)
                    put("box_top", face.boxTop)
                    put("box_right", face.boxRight)
                    put("box_bottom", face.boxBottom)
                    put("detection_confidence", face.confidence)
                    put("quality_score", face.quality)
                    put("created_at", now)
                }
                db.insertWithOnConflict("faces", null, fVals, SQLiteDatabase.CONFLICT_REPLACE)
                deleteMatchingDismissedBoxes(db, face.mediaUri, resolvedEngineId, face)
                affectedClusters[cId] = resolvedEngineId to face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                restored++
            }
            affectedClusters.forEach { (clusterId, meta) ->
                recomputeCentroid(db, clusterId, meta.first, meta.second)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (restored > 0) {
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
        return restored
    }

    /**
     * Returns true if a detected bounding box significantly overlaps a user-dismissed false detection
     * on the same photo, preventing re-indexing from bringing dismissed detections back.
     */
    fun isFaceBoxDismissed(
        mediaUri: String,
        bounds: RectF?,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        iouThreshold: Float = 0.45f
    ): Boolean {
        if (bounds == null || bounds.width() <= 0f || bounds.height() <= 0f) return false
        val db = readableDatabase
        return runCatching {
            db.rawQuery(
                "SELECT box_left, box_top, box_right, box_bottom FROM dismissed_face_boxes WHERE media_uri=? AND engine_id=?",
                arrayOf(mediaUri, engineId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val l = cursor.getFloat(0)
                    val t = cursor.getFloat(1)
                    val r = cursor.getFloat(2)
                    val b = cursor.getFloat(3)
                    val interLeft = maxOf(bounds.left, l)
                    val interTop = maxOf(bounds.top, t)
                    val interRight = minOf(bounds.right, r)
                    val interBottom = minOf(bounds.bottom, b)
                    if (interRight > interLeft && interBottom > interTop) {
                        val interArea = (interRight - interLeft) * (interBottom - interTop)
                        val areaA = bounds.width() * bounds.height()
                        val areaB = (r - l).coerceAtLeast(0f) * (b - t).coerceAtLeast(0f)
                        val unionArea = (areaA + areaB - interArea).coerceAtLeast(1e-5f)
                        if (interArea / unionArea >= iouThreshold) {
                            return@use true
                        }
                    }
                }
                false
            }
        }.getOrDefault(false)
    }

    /**
     * Updates the bounding box (in EXIF-oriented original image pixel coordinates) for a detected face.
     * When [newEmbedding] is supplied (e.g. re-extracted from the corrected crop), updates the stored
     * embedding and recomputes the cluster centroid.
     */
    @Synchronized
    fun updateFaceBoundingBox(
        mediaUri: String,
        faceIndex: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        newEmbedding: FloatArray? = null
    ): Boolean {
        val safeLeft = minOf(left, right).coerceAtLeast(0f)
        val safeRight = maxOf(left, right).coerceAtLeast(safeLeft + 4f)
        val safeTop = minOf(top, bottom).coerceAtLeast(0f)
        val safeBottom = maxOf(top, bottom).coerceAtLeast(safeTop + 4f)

        val db = writableDatabase
        var clusterId: String? = null
        var modelVersion = BuffaloLFaceEngine.MODEL_VERSION
        var prevLeft = 0f
        var prevTop = 0f
        var prevRight = 0f
        var prevBottom = 0f
        var hadPreviousBox = false
        db.rawQuery(
            "SELECT cluster_id, model_version, box_left, box_top, box_right, box_bottom FROM faces WHERE media_uri=? AND face_index=? AND engine_id=?",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                clusterId = if (cursor.isNull(0)) null else cursor.getString(0)
                if (!cursor.isNull(1)) modelVersion = cursor.getString(1)
                prevLeft = cursor.getFloat(2)
                prevTop = cursor.getFloat(3)
                prevRight = cursor.getFloat(4)
                prevBottom = cursor.getFloat(5)
                hadPreviousBox = true
            }
        }

        val values = ContentValues().apply {
            put("box_left", safeLeft)
            put("box_top", safeTop)
            put("box_right", safeRight)
            put("box_bottom", safeBottom)
            if (newEmbedding != null && newEmbedding.isNotEmpty()) {
                val normalized = normalize(newEmbedding)
                put("embedding", floatsToBytes(normalized))
                put("embedding_dim", normalized.size)
            }
        }
        val updated = db.update(
            "faces",
            values,
            "media_uri=? AND face_index=? AND engine_id=?",
            arrayOf(mediaUri, faceIndex.toString(), engineId)
        )
        if (updated > 0) {
            if (newEmbedding != null && newEmbedding.isNotEmpty() && !clusterId.isNullOrBlank()) {
                recomputeCentroid(db, clusterId!!, engineId, modelVersion)
            }
            recordFeedback(
                db = db,
                type = "ADJUST_FACE_BOX",
                sourceId = "$mediaUri#$faceIndex",
                targetId = "%.1f,%.1f,%.1f,%.1f".format(java.util.Locale.US, safeLeft, safeTop, safeRight, safeBottom),
                engineId = engineId
            )
            if (hadPreviousBox) {
                recordCorrectionHistory(
                    db = db,
                    engineId = engineId,
                    actionType = CorrectionActionType.UPDATE_FACE_BOX,
                    summary = "Adjusted face bounding box",
                    payloadJson = CorrectionHistoryCodec.encodeFaceBoxPayload(
                        FaceBoxUndoPayload(
                            mediaUri = mediaUri,
                            faceIndex = faceIndex,
                            engineId = engineId,
                            prevLeft = prevLeft,
                            prevTop = prevTop,
                            prevRight = prevRight,
                            prevBottom = prevBottom
                        )
                    )
                )
            }
            runCatching { FaceThumbnailHelper.invalidate(mediaUri, appContext) }
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
        return updated > 0
    }

    /**
     * Manually adds a missed face tag on a photo with a user-drawn bounding box.
     */
    @Synchronized
    fun addManualFaceTag(
        mediaUri: String,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        targetPersonId: String? = null,
        newPersonName: String = "",
        rawEmbedding: FloatArray? = null,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): Pair<Int, String> {
        val safeLeft = minOf(left, right).coerceAtLeast(0f)
        val safeRight = maxOf(left, right).coerceAtLeast(safeLeft + 4f)
        val safeTop = minOf(top, bottom).coerceAtLeast(0f)
        val safeBottom = maxOf(top, bottom).coerceAtLeast(safeTop + 4f)

        val db = writableDatabase
        val now = System.currentTimeMillis()
        val nextIndex = db.rawQuery(
            "SELECT COALESCE(MAX(face_index), -1) + 1 FROM faces WHERE media_uri=? AND engine_id=?",
            arrayOf(mediaUri, engineId)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

        val resolvedModelVersion = if (engineId == EnteFaceConstants.ENGINE_ID) {
            EnteFaceConstants.MODEL_VERSION
        } else {
            BuffaloLFaceEngine.MODEL_VERSION
        }
        val defaultDim = if (engineId == EnteFaceConstants.ENGINE_ID) {
            EnteFaceConstants.EMBEDDING_DIMENSION
        } else {
            BuffaloLFaceEngine.EMBEDDING_DIMENSION
        }
        val dim = rawEmbedding?.takeIf { it.isNotEmpty() }?.size ?: defaultDim
        val emb = if (rawEmbedding != null && rawEmbedding.isNotEmpty()) {
            normalize(rawEmbedding)
        } else {
            FloatArray(dim)
        }

        val resolvedPersonId = targetPersonId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        var resolvedClusterId: String? = null
        var reusedExistingCluster = false

        db.beginTransaction()
        try {
            if (targetPersonId.isNullOrBlank()) {
                val pVals = ContentValues().apply {
                    put("id", resolvedPersonId)
                    put("name", newPersonName.trim().take(80))
                    put("cover_face_id", "$engineId#$mediaUri#$nextIndex")
                    put("cover_media_uri", mediaUri)
                    put("cover_face_index", nextIndex)
                    put("engine_id", engineId)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
            } else {
                db.rawQuery(
                    "SELECT id FROM clusters WHERE person_id=? AND engine_id=? ORDER BY face_count DESC LIMIT 1",
                    arrayOf(resolvedPersonId, engineId)
                ).use { c ->
                    if (c.moveToFirst()) {
                        resolvedClusterId = c.getString(0)
                        reusedExistingCluster = true
                    }
                }
            }

            if (resolvedClusterId == null) {
                resolvedClusterId = UUID.randomUUID().toString()
                val cVals = ContentValues().apply {
                    put("id", resolvedClusterId)
                    put("person_id", resolvedPersonId)
                    put("display_name", getPersonName(db, resolvedPersonId))
                    put("centroid", floatsToBytes(emb))
                    put("embedding_dim", dim)
                    put("engine_id", engineId)
                    put("model_version", resolvedModelVersion)
                    put("face_count", 1)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("clusters", null, cVals, SQLiteDatabase.CONFLICT_REPLACE)
            }

            val fVals = ContentValues().apply {
                put("media_uri", mediaUri)
                put("face_index", nextIndex)
                put("engine_id", engineId)
                put("face_id", "$engineId#$mediaUri#$nextIndex")
                put("cluster_id", resolvedClusterId)
                put("person_id", resolvedPersonId)
                put("embedding", floatsToBytes(emb))
                put("model_version", resolvedModelVersion)
                put("embedding_dim", dim)
                put("box_left", safeLeft)
                put("box_top", safeTop)
                put("box_right", safeRight)
                put("box_bottom", safeBottom)
                put("detection_confidence", 1.0f)
                put("quality_score", 0.9f)
                put("created_at", now)
            }
            db.insertWithOnConflict("faces", null, fVals, SQLiteDatabase.CONFLICT_REPLACE)
            if (rawEmbedding != null && rawEmbedding.isNotEmpty()) {
                recomputeCentroid(db, resolvedClusterId!!, engineId, resolvedModelVersion)
            } else if (reusedExistingCluster) {
                db.execSQL(
                    "UPDATE clusters SET face_count = (SELECT COUNT(*) FROM faces WHERE cluster_id = ?), updated_at = ? WHERE id = ?",
                    arrayOf<Any>(resolvedClusterId!!, now, resolvedClusterId!!)
                )
            }
            val totalMediaFaces = db.rawQuery(
                "SELECT COUNT(*) FROM faces WHERE media_uri=? AND engine_id=?",
                arrayOf(mediaUri, engineId)
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 1 }
            val idxUpdate = ContentValues().apply {
                put("face_count", totalMediaFaces)
                put("status", "done")
                putNull("error_message")
                put("indexed_at", now)
            }
            val updatedIndexed = db.update(
                "indexed_media",
                idxUpdate,
                "media_uri=? AND engine_id=?",
                arrayOf(mediaUri, engineId)
            )
            if (updatedIndexed == 0) {
                idxUpdate.put("media_uri", mediaUri)
                idxUpdate.put("engine_id", engineId)
                db.insertWithOnConflict("indexed_media", null, idxUpdate, SQLiteDatabase.CONFLICT_REPLACE)
            }
            recordFeedback(
                db = db,
                type = "ASSIGN_FACE_TO_PERSON",
                sourceId = "$engineId#$mediaUri#$nextIndex",
                targetId = resolvedPersonId,
                notes = "manual_add_face",
                engineId = engineId
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
        return nextIndex to resolvedPersonId
    }

    @Synchronized
    fun setPersonPinned(personId: String, pinned: Boolean) {
        val vals = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun setPersonIsMe(personId: String, isMe: Boolean, engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (isMe) {
                val clearVals = ContentValues().apply { put("is_me", 0) }
                db.update("people", clearVals, "engine_id=?", arrayOf(engineId))
            }
            val vals = ContentValues().apply {
                put("is_me", if (isMe) 1 else 0)
                put("updated_at", System.currentTimeMillis())
            }
            db.update("people", vals, "id=?", arrayOf(personId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun setPersonIsPet(personId: String, isPet: Boolean) {
        val vals = ContentValues().apply {
            put("is_pet", if (isPet) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun setPersonShowLess(personId: String, showLess: Boolean) {
        val vals = ContentValues().apply {
            put("show_less", if (showLess) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun updatePersonProfile(
        personId: String,
        name: String? = null,
        relationship: String = "",
        aliases: String = "",
        birthday: String = ""
    ) {
        val cleanName = name?.trim()?.take(80)
        val vals = ContentValues().apply {
            if (cleanName != null) {
                put("name", cleanName)
            }
            put("relationship", relationship.trim().take(60))
            put("aliases", aliases.trim().take(160))
            put("birthday", birthday.trim().take(40))
            put("updated_at", System.currentTimeMillis())
        }
        val db = writableDatabase
        db.update("people", vals, "id=?", arrayOf(personId))
        if (cleanName != null) {
            val clusterVals = ContentValues().apply { put("display_name", cleanName) }
            db.update("clusters", clusterVals, "person_id=?", arrayOf(personId))
        }
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun setPersonCoverFace(
        personId: String,
        mediaUri: String,
        faceIndex: Int,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) {
        val db = writableDatabase
        val resolvedEngineId = db.rawQuery(
            "SELECT engine_id FROM people WHERE id=? LIMIT 1",
            arrayOf(personId)
        ).use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } ?: engineId else engineId
        }
        val vals = ContentValues().apply {
            put("cover_face_id", "$resolvedEngineId#$mediaUri#$faceIndex")
            put("cover_media_uri", mediaUri)
            put("cover_face_index", faceIndex)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("people", vals, "id=?", arrayOf(personId))
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun clearPersonCover(personId: String) {
        val vals = ContentValues().apply {
            putNull("cover_face_id")
            putNull("cover_media_uri")
            putNull("cover_face_index")
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update("people", vals, "id=?", arrayOf(personId))
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    /**
     * Merges [sourcePersonIds] into [targetPersonId] and returns a [MergeUndoSnapshot] so the
     * user can undo the merge cleanly.
     */
    @Synchronized
    fun mergePeopleWithUndoSnapshot(
        sourcePersonIds: List<String>,
        targetPersonId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): MergeUndoSnapshot? {
        val cleanSources = sourcePersonIds.distinct().filter { it.isNotBlank() && it != targetPersonId }
        if (cleanSources.isEmpty()) return null

        val db = readableDatabase
        val resolvedEngineId = db.rawQuery(
            "SELECT engine_id FROM people WHERE id=? LIMIT 1",
            arrayOf(targetPersonId)
        ).use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } ?: engineId else engineId
        }
        val previousTargetName = getPersonName(db, targetPersonId)
        val removedPeople = mutableListOf<RestorablePersonRecord>()
        val movedFaces = mutableListOf<StoredFace>()
        val migratedVideoTracks = mutableListOf<MigratedVideoTrackRef>()
        val migratedPetDetections = mutableListOf<MigratedPetDetectionRef>()

        for (srcId in cleanSources) {
            var srcEngineId = resolvedEngineId
            readRestorablePersonRecord(db, srcId)?.let { rec ->
                if (rec.engineId.isNotBlank()) srcEngineId = rec.engineId
                removedPeople += rec
            }
            movedFaces += faceReferencesForPerson(db, srcId, srcEngineId)
            db.rawQuery(
                "SELECT id, cluster_id FROM video_face_tracks WHERE person_id=?",
                arrayOf(srcId)
            ).use { c ->
                while (c.moveToNext()) {
                    migratedVideoTracks += MigratedVideoTrackRef(
                        trackId = c.getString(0),
                        previousPersonId = srcId,
                        previousClusterId = if (c.isNull(1)) null else c.getString(1)
                    )
                }
            }
            db.rawQuery(
                "SELECT id FROM pet_detections WHERE person_id=?",
                arrayOf(srcId)
            ).use { c ->
                while (c.moveToNext()) {
                    migratedPetDetections += MigratedPetDetectionRef(
                        detectionId = c.getString(0),
                        previousPersonId = srcId
                    )
                }
            }
        }

        val merged = mergeMultiplePeople(cleanSources, targetPersonId)
        if (merged == 0) return null
        val snapshot = MergeUndoSnapshot(
            targetPersonId = targetPersonId,
            engineId = resolvedEngineId,
            removedPeople = removedPeople,
            movedFaces = movedFaces,
            migratedVideoTracks = migratedVideoTracks,
            migratedPetDetections = migratedPetDetections,
            previousTargetName = previousTargetName
        )
        val targetLabel = getPersonName(targetPersonId).ifBlank { "person" }
        val payloadJson = JSONObject(CorrectionHistoryCodec.encodeMergeSnapshot(snapshot)).apply {
            put("removedPeople", encodeRestorablePeopleArray(snapshot.removedPeople))
            if (snapshot.migratedVideoTracks.isNotEmpty()) {
                put("migratedVideoTracks", JSONArray().apply {
                    snapshot.migratedVideoTracks.forEach { t ->
                        put(JSONObject().apply {
                            put("trackId", t.trackId)
                            put("previousPersonId", t.previousPersonId)
                            put("previousClusterId", t.previousClusterId ?: JSONObject.NULL)
                        })
                    }
                })
            }
            if (snapshot.migratedPetDetections.isNotEmpty()) {
                put("migratedPetDetections", JSONArray().apply {
                    snapshot.migratedPetDetections.forEach { pd ->
                        put(JSONObject().apply {
                            put("detectionId", pd.detectionId)
                            put("previousPersonId", pd.previousPersonId)
                        })
                    }
                })
            }
        }.toString()
        val recordedHistoryId = recordCorrectionHistory(
            db = writableDatabase,
            engineId = resolvedEngineId,
            actionType = CorrectionActionType.MERGE_PEOPLE,
            summary = "Merged ${cleanSources.size} group${if (cleanSources.size == 1) "" else "s"} into $targetLabel",
            payloadJson = payloadJson
        )
        val persistedHistoryId = recordedHistoryId.takeIf { payloadJson.length <= 1_000_000 }
        return snapshot.copy(correctionHistoryId = persistedHistoryId)
    }

    /**
     * Reverses a prior [mergePeopleWithUndoSnapshot].
     */
    @Synchronized
    fun undoMerge(snapshot: MergeUndoSnapshot): Boolean {
        if (snapshot.removedPeople.isEmpty() &&
            snapshot.movedFaces.isEmpty() &&
            snapshot.migratedVideoTracks.isEmpty() &&
            snapshot.migratedPetDetections.isEmpty()
        ) return false
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val affectedClusters = mutableMapOf<String, String>()

        db.beginTransaction()
        try {
            for (person in snapshot.removedPeople) {
                upsertRestorablePerson(db, person, now)
            }

            val targetPersonVals = ContentValues().apply {
                put("name", snapshot.previousTargetName)
                put("updated_at", now)
            }
            db.update("people", targetPersonVals, "id=?", arrayOf(snapshot.targetPersonId))
            val targetClusterVals = ContentValues().apply {
                put("display_name", snapshot.previousTargetName)
                put("updated_at", now)
            }
            db.update(
                "clusters",
                targetClusterVals,
                "person_id=? AND engine_id=?",
                arrayOf(snapshot.targetPersonId, snapshot.engineId)
            )

            for (face in snapshot.movedFaces) {
                val origPersonId = face.personId ?: continue
                val origClusterId = face.clusterId.ifBlank { UUID.randomUUID().toString() }
                val origPersonName = getPersonName(db, origPersonId)
                val seedDim = if (face.embedding.isNotEmpty()) face.embedding.size else expectedEmbeddingDim(face.engineId)
                val cVals = ContentValues().apply {
                    put("id", origClusterId)
                    put("person_id", origPersonId)
                    put("display_name", origPersonName)
                    put("centroid", floatsToBytes(face.embedding))
                    put("embedding_dim", seedDim)
                    put("engine_id", face.engineId)
                    put("model_version", face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION })
                    put("face_count", 1)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("clusters", null, cVals, SQLiteDatabase.CONFLICT_IGNORE)
                val updCluster = ContentValues().apply {
                    put("person_id", origPersonId)
                    put("display_name", origPersonName)
                    put("updated_at", now)
                }
                db.update("clusters", updCluster, "id=?", arrayOf(origClusterId))

                val fVals = ContentValues().apply {
                    put("person_id", origPersonId)
                    put("cluster_id", origClusterId)
                }
                db.update(
                    "faces",
                    fVals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(face.mediaUri, face.faceIndex.toString(), face.engineId)
                )
                affectedClusters[origClusterId] = face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
            }

            for (trackRef in snapshot.migratedVideoTracks) {
                val tVals = ContentValues().apply {
                    put("person_id", trackRef.previousPersonId)
                    if (trackRef.previousClusterId != null) {
                        put("cluster_id", trackRef.previousClusterId)
                    } else {
                        putNull("cluster_id")
                    }
                }
                db.update("video_face_tracks", tVals, "id=?", arrayOf(trackRef.trackId))
            }

            for (petRef in snapshot.migratedPetDetections) {
                val pdVals = ContentValues().apply {
                    put("person_id", petRef.previousPersonId)
                }
                db.update("pet_detections", pdVals, "id=?", arrayOf(petRef.detectionId))
            }

            affectedClusters.forEach { (clusterId, mv) ->
                recomputeCentroid(db, clusterId, snapshot.engineId, mv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
        return true
    }

    /**
     * Proactively finds pairs of distinct visible people whose centroids are very close,
     * excluding pairs previously dismissed via [dismissMergeSuggestion].
     */
    fun findDuplicatePersonSuggestions(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        maxCosineDistance: Float = 0.36f,
        limit: Int = 10
    ): List<DuplicatePersonSuggestion> {
        if (limit <= 0) return emptyList()
        val cacheKey = "$engineId|$maxCosineDistance|$limit"
        val currentVersion = FaceStoreEvents.currentVersion()
        duplicateSuggestionsCache[cacheKey]?.takeIf { it.version == currentVersion }?.let {
            return it.suggestions
        }
        val versionBefore = FaceStoreEvents.currentVersion()

        val db = readableDatabase
        val rejectedPairs = HashSet<String>()
        db.rawQuery(
            "SELECT source_id, target_id FROM face_feedback WHERE engine_id=? AND feedback_type='REJECT_MERGE_SUGGESTION'",
            arrayOf(engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val a = cursor.getString(0) ?: continue
                val b = cursor.getString(1) ?: continue
                rejectedPairs += canonicalPairKey(a, b)
            }
        }

        data class CentroidItem(
            val personIdx: Int,
            val vector: FloatArray
        )

        val personIds = ArrayList<String>()
        val personIndexById = HashMap<String, Int>()
        val itemsByDim = HashMap<Int, ArrayList<CentroidItem>>()

        db.rawQuery(
            """SELECT p.id, c.centroid
               FROM people p
               INNER JOIN clusters c ON c.person_id = p.id
               WHERE p.engine_id = ?
                 AND c.engine_id = ?
                 AND COALESCE(p.is_hidden, 0) = 0
                 AND COALESCE(p.allow_recognition, 1) = 1
                 AND COALESCE(p.entity_type, 'human') != 'pet'
                 AND c.centroid IS NOT NULL""".trimIndent(),
            arrayOf(engineId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val pId = cursor.getString(0) ?: continue
                val blob = cursor.getBlob(1) ?: continue
                val vec = normalize(bytesToFloats(blob))
                if (vec.isEmpty()) continue
                val pIdx = personIndexById.getOrPut(pId) {
                    val idx = personIds.size
                    personIds.add(pId)
                    idx
                }
                itemsByDim.getOrPut(vec.size) { ArrayList() }.add(CentroidItem(pIdx, vec))
            }
        }

        if (personIds.size < 2) {
            if (FaceStoreEvents.currentVersion() == versionBefore) {
                duplicateSuggestionsCache[cacheKey] = CachedDuplicateSuggestionsEntry(emptyList(), versionBefore)
            }
            return emptyList()
        }

        // Pre-map rejected string pair keys to packed Long person-index pairs for O(1) allocation-free checks.
        val rejectedIndexPairs = HashSet<Long>(rejectedPairs.size)
        for (pair in rejectedPairs) {
            val sep = pair.indexOf('|')
            if (sep <= 0) continue
            val idxA = personIndexById[pair.substring(0, sep)] ?: continue
            val idxB = personIndexById[pair.substring(sep + 1)] ?: continue
            val lo = minOf(idxA, idxB).toLong()
            val hi = maxOf(idxA, idxB).toLong()
            rejectedIndexPairs.add((lo shl 32) or (hi and 0xffffffffL))
        }

        // Exact metric-space pivot pruning: for unit vectors u, v, ||u - v||_2 = sqrt(2 * cosineDistance(u, v)).
        // By the triangle inequality, |d(u, q) - d(v, q)| <= ||u - v||_2 <= r must hold for every pivot q,
        // guaranteeing zero false negatives while pruning the vast majority of distant pairs in O(M log M).
        val chordThreshold = sqrt((2f * maxCosineDistance.coerceIn(0f, 2f)).toDouble()).toFloat() + 1e-4f
        val bestDistByPair = HashMap<Long, Float>()

        for ((_, items) in itemsByDim) {
            val m = items.size
            if (m < 2) continue

            if (m <= 32) {
                for (i in 0 until m) {
                    val a = items[i]
                    for (j in i + 1 until m) {
                        val b = items[j]
                        if (a.personIdx == b.personIdx) continue
                        val lo = minOf(a.personIdx, b.personIdx).toLong()
                        val hi = maxOf(a.personIdx, b.personIdx).toLong()
                        val pairKey = (lo shl 32) or (hi and 0xffffffffL)
                        if (pairKey in rejectedIndexPairs) continue
                        val d = cosineDistance(a.vector, b.vector)
                        if (d <= maxCosineDistance) {
                            val prev = bestDistByPair[pairKey]
                            if (prev == null || d < prev) bestDistByPair[pairKey] = d
                        }
                    }
                }
                continue
            }

            // Select up to 8 well-spread pivots via deterministic farthest-first traversal in O(M * K * D).
            val kPivots = minOf(8, m)
            val pivotDists = Array(kPivots) { FloatArray(m) }
            val minDistToChosen = FloatArray(m) { Float.POSITIVE_INFINITY }
            var nextPivotIdx = 0
            for (k in 0 until kPivots) {
                val pivotVec = items[nextPivotIdx].vector
                var farthestIdx = 0
                var farthestDist = -1f
                val distRow = pivotDists[k]
                for (i in 0 until m) {
                    val cd = cosineDistance(items[i].vector, pivotVec)
                    val ed = sqrt((2f * cd).toDouble()).toFloat()
                    distRow[i] = ed
                    if (ed < minDistToChosen[i]) minDistToChosen[i] = ed
                    if (minDistToChosen[i] > farthestDist) {
                        farthestDist = minDistToChosen[i]
                        farthestIdx = i
                    }
                }
                nextPivotIdx = farthestIdx
            }

            // Sort indices by distance to primary pivot 0 so the inner loop terminates early as soon as
            // p0[j] - p0[i] > chordThreshold.
            val order = Array(m) { it }
            order.sortWith(compareBy { pivotDists[0][it] })
            val p0 = pivotDists[0]

            for (posI in 0 until m) {
                val idxI = order[posI]
                val itemI = items[idxI]
                val d0I = p0[idxI]
                for (posJ in posI + 1 until m) {
                    val idxJ = order[posJ]
                    if (p0[idxJ] - d0I > chordThreshold) break
                    val itemJ = items[idxJ]
                    if (itemI.personIdx == itemJ.personIdx) continue

                    var pruned = false
                    for (k in 1 until kPivots) {
                        if (abs(pivotDists[k][idxJ] - pivotDists[k][idxI]) > chordThreshold) {
                            pruned = true
                            break
                        }
                    }
                    if (pruned) continue

                    val lo = minOf(itemI.personIdx, itemJ.personIdx).toLong()
                    val hi = maxOf(itemI.personIdx, itemJ.personIdx).toLong()
                    val pairKey = (lo shl 32) or (hi and 0xffffffffL)
                    if (pairKey in rejectedIndexPairs) continue

                    val d = cosineDistance(itemI.vector, itemJ.vector)
                    if (d <= maxCosineDistance) {
                        val prev = bestDistByPair[pairKey]
                        if (prev == null || d < prev) bestDistByPair[pairKey] = d
                    }
                }
            }
        }

        val result = bestDistByPair.entries
            .sortedBy { it.value }
            .take(limit)
            .map { (pairKey, bestDist) ->
                val idxA = (pairKey ushr 32).toInt()
                val idxB = (pairKey and 0xffffffffL).toInt()
                val simPct = ((1f - bestDist).coerceIn(0f, 1f) * 100f).toInt()
                DuplicatePersonSuggestion(
                    personAId = personIds[idxA],
                    personBId = personIds[idxB],
                    distance = bestDist,
                    similarityPercent = simPct
                )
            }
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            duplicateSuggestionsCache[cacheKey] = CachedDuplicateSuggestionsEntry(result, versionBefore)
        }
        return result
    }

    @Synchronized
    fun dismissMergeSuggestion(
        personAId: String,
        personBId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ) {
        val (a, b) = if (personAId <= personBId) personAId to personBId else personBId to personAId
        recordFeedback(
            db = writableDatabase,
            type = "REJECT_MERGE_SUGGESTION",
            sourceId = a,
            targetId = b,
            engineId = engineId
        )
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    private fun canonicalPairKey(a: String, b: String): String =
        if (a <= b) "$a|$b" else "$b|$a"

    /**
     * Returns normalized cluster centroids for all named, non-hidden people under [engineId].
     */
    fun getNamedPersonCentroids(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<NamedPersonPrototype> {
        val currentVersion = FaceStoreEvents.currentVersion()
        namedPrototypesCacheByEngine[engineId]?.takeIf { it.version == currentVersion }?.let {
            return it.prototypes
        }
        val versionBefore = FaceStoreEvents.currentVersion()

        val db = readableDatabase
        val namesByPersonId = LinkedHashMap<String, String>()
        val centroidsByPersonId = LinkedHashMap<String, MutableList<FloatArray>>()

        db.rawQuery(
            """
            SELECT p.id, p.name, c.centroid
            FROM people p
            INNER JOIN clusters c ON c.person_id = p.id
            WHERE p.engine_id = ?
              AND c.engine_id = ?
              AND COALESCE(p.is_hidden, 0) = 0
              AND TRIM(COALESCE(p.name, '')) != ''
              AND LOWER(TRIM(p.name)) != 'unknown'
              AND c.centroid IS NOT NULL
            """.trimIndent(),
            arrayOf(engineId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val personId = cursor.getString(0) ?: continue
                val displayName = cursor.getString(1)?.trim().orEmpty()
                if (displayName.isEmpty()) continue
                val blob = cursor.getBlob(2) ?: continue
                val vector = normalize(bytesToFloats(blob))
                if (vector.isEmpty()) continue
                namesByPersonId[personId] = displayName
                centroidsByPersonId.getOrPut(personId) { mutableListOf() }.add(vector)
            }
        }

        // Only read face embedding BLOBs for named people who have no cluster centroid row.
        db.rawQuery(
            """
            SELECT p.id, p.name, f.embedding
            FROM people p
            INNER JOIN faces f ON f.person_id = p.id
            WHERE p.engine_id = ?
              AND f.engine_id = ?
              AND COALESCE(p.is_hidden, 0) = 0
              AND TRIM(COALESCE(p.name, '')) != ''
              AND LOWER(TRIM(p.name)) != 'unknown'
              AND f.embedding IS NOT NULL
              AND NOT EXISTS (
                  SELECT 1 FROM clusters c
                  WHERE c.person_id = p.id AND c.engine_id = p.engine_id AND c.centroid IS NOT NULL
              )
            """.trimIndent(),
            arrayOf(engineId, engineId)
        ).use { cursor ->
            val fallbackVectors = LinkedHashMap<String, MutableList<FloatArray>>()
            while (cursor.moveToNext()) {
                val personId = cursor.getString(0) ?: continue
                if (personId in centroidsByPersonId) continue
                val displayName = cursor.getString(1)?.trim().orEmpty()
                if (displayName.isEmpty()) continue
                val blob = cursor.getBlob(2) ?: continue
                val vector = bytesToFloats(blob)
                if (vector.isEmpty()) continue
                namesByPersonId[personId] = displayName
                fallbackVectors.getOrPut(personId) { mutableListOf() }.add(vector)
            }
            fallbackVectors.forEach { (personId, vectors) ->
                val dim = vectors.first().size
                val mean = FloatArray(dim)
                vectors.forEach { vec ->
                    if (vec.size == dim) {
                        for (i in 0 until dim) mean[i] += vec[i]
                    }
                }
                centroidsByPersonId[personId] = mutableListOf(normalize(mean))
            }
        }

        val prototypes = namesByPersonId.mapNotNull { (personId, displayName) ->
            val centroids = centroidsByPersonId[personId].orEmpty()
            if (centroids.isEmpty()) null
            else NamedPersonPrototype(
                personId = personId,
                displayName = displayName,
                centroids = centroids
            )
        }
        if (FaceStoreEvents.currentVersion() == versionBefore) {
            namedPrototypesCacheByEngine[engineId] = CachedNamedPrototypesEntry(prototypes, versionBefore)
        }
        return prototypes
    }

    private fun getPersonName(db: SQLiteDatabase, personId: String): String {
        return db.rawQuery("SELECT name FROM people WHERE id=?", arrayOf(personId))
            .use { if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else "" }
    }


    // --- Granular Per-Person Privacy Controls (Recognition, Memories, Search independently) ---

    @Synchronized
    fun setPersonPrivacy(
        personId: String,
        allowRecognition: Boolean,
        allowMemories: Boolean,
        allowSearch: Boolean,
        recordHistory: Boolean = true
    ) {
        if (personId.isBlank()) return
        val db = writableDatabase
        val prev = getPersonPrivacy(personId)
        var engineId = BuffaloLFaceEngine.ENGINE_ID
        var personName = ""
        db.rawQuery("SELECT engine_id, name FROM people WHERE id=?", arrayOf(personId)).use { c ->
            if (c.moveToFirst()) {
                if (!c.isNull(0)) engineId = c.getString(0)
                if (!c.isNull(1)) personName = c.getString(1).orEmpty()
            }
        }
        val vals = ContentValues().apply {
            put("allow_recognition", if (allowRecognition) 1 else 0)
            put("allow_memories", if (allowMemories) 1 else 0)
            put("allow_search", if (allowSearch) 1 else 0)
            put("updated_at", System.currentTimeMillis())
        }
        db.update("people", vals, "id=?", arrayOf(personId))
        if (!allowRecognition) {
            db.delete(
                "review_suggestions",
                "suggested_person_id=? AND status='pending'",
                arrayOf(personId)
            )
        }
        if (recordHistory && (prev.allowRecognition != allowRecognition || prev.allowMemories != allowMemories || prev.allowSearch != allowSearch)) {
            val label = personName.ifBlank { "person" }
            recordCorrectionHistory(
                db = db,
                engineId = engineId,
                actionType = CorrectionActionType.UPDATE_PRIVACY,
                summary = "Updated privacy for $label",
                payloadJson = CorrectionHistoryCodec.encodePrivacyPayload(
                    PrivacyUndoPayload(
                        personId = personId,
                        prevAllowRecognition = prev.allowRecognition,
                        prevAllowMemories = prev.allowMemories,
                        prevAllowSearch = prev.allowSearch,
                        newAllowRecognition = allowRecognition,
                        newAllowMemories = allowMemories,
                        newAllowSearch = allowSearch
                    )
                )
            )
        }
        clearPeopleMemoryCache()
        FaceStoreEvents.notifyAllUpdated()
    }

    @Synchronized
    fun setPersonAllowRecognition(personId: String, allow: Boolean) {
        val current = getPersonPrivacy(personId)
        setPersonPrivacy(personId, allow, current.allowMemories, current.allowSearch)
    }

    @Synchronized
    fun setPersonAllowMemories(personId: String, allow: Boolean) {
        val current = getPersonPrivacy(personId)
        setPersonPrivacy(personId, current.allowRecognition, allow, current.allowSearch)
    }

    @Synchronized
    fun setPersonAllowSearch(personId: String, allow: Boolean) {
        val current = getPersonPrivacy(personId)
        setPersonPrivacy(personId, current.allowRecognition, current.allowMemories, allow)
    }

    fun getPersonPrivacy(personId: String): PersonPrivacySettings {
        return readableDatabase.rawQuery(
            "SELECT COALESCE(allow_recognition, 1), COALESCE(allow_memories, 1), COALESCE(allow_search, 1) FROM people WHERE id=?",
            arrayOf(personId)
        ).use { c ->
            if (c.moveToFirst()) {
                PersonPrivacySettings(
                    allowRecognition = c.getInt(0) == 1,
                    allowMemories = c.getInt(1) == 1,
                    allowSearch = c.getInt(2) == 1
                )
            } else {
                PersonPrivacySettings()
            }
        }
    }

    fun getRecognitionDisabledPersonIds(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            "SELECT id FROM people WHERE engine_id=? AND COALESCE(allow_recognition, 1) = 0",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

    fun getMemoriesDisabledPersonIds(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            "SELECT id FROM people WHERE engine_id=? AND COALESCE(allow_memories, 1) = 0",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

    fun getMemoriesDisabledPersonNames(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            "SELECT name FROM people WHERE engine_id=? AND COALESCE(allow_memories, 1) = 0 AND TRIM(name) != ''",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0).trim() }
        return out
    }

    fun getSearchDisabledPersonIds(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            "SELECT id FROM people WHERE engine_id=? AND COALESCE(allow_search, 1) = 0",
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

    /**
     * Returns all media URIs that contain at least one person whose Memories privacy toggle is disabled.
     */
    fun getMemoryExcludedMediaUris(engineId: String = BuffaloLFaceEngine.ENGINE_ID): Set<String> {
        val out = LinkedHashSet<String>()
        readableDatabase.rawQuery(
            """SELECT DISTINCT f.media_uri
               FROM faces f
               INNER JOIN people p ON f.person_id = p.id
               WHERE f.engine_id=? AND COALESCE(p.allow_memories, 1) = 0""".trimIndent(),
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        readableDatabase.rawQuery(
            """SELECT DISTINCT pd.media_uri
               FROM pet_detections pd
               INNER JOIN people p ON pd.person_id = p.id
               WHERE pd.engine_id=? AND COALESCE(p.allow_memories, 1) = 0""".trimIndent(),
            arrayOf(engineId)
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

    // --- Automatic Pet Recognition & Clustering Storage ---

    /**
     * Stores an automatically detected pet observation and clusters it within the same species
     * against existing `entity_type = 'pet'` identities (never mixing species or human clusters).
     */
    @Synchronized
    fun addOrClusterPetDetection(
        detection: PetDetection,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        maxDistance: Float = PetRecognitionEngine.DEFAULT_PET_CLUSTER_DISTANCE
    ): String? {
        if (detection.mediaUri.isBlank() || detection.visualEmbedding.isEmpty()) return null
        val normEmb = normalize(detection.visualEmbedding)
        val db = writableDatabase
        val now = System.currentTimeMillis()

        // Check if this exact media/pet_index was already persisted.
        val existingPersonId = db.rawQuery(
            "SELECT person_id FROM pet_detections WHERE media_uri=? AND pet_index=? AND engine_id=?",
            arrayOf(detection.mediaUri, detection.petIndex.toString(), engineId)
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }

        var matchedPersonId: String? = existingPersonId
        if (matchedPersonId == null) {
            var bestDist = Float.POSITIVE_INFINITY
            db.rawQuery(
                """SELECT pd.person_id, pd.embedding, pd.breed_hint
                   FROM pet_detections pd
                   INNER JOIN people p ON pd.person_id = p.id
                   WHERE pd.engine_id=?
                     AND pd.species=?
                     AND COALESCE(p.entity_type, 'human') = 'pet'
                     AND COALESCE(p.allow_recognition, 1) = 1
                     AND pd.embedding IS NOT NULL""".trimIndent(),
                arrayOf(engineId, detection.species.label)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val pId = cursor.getString(0) ?: continue
                    val emb = bytesToFloats(cursor.getBlob(1))
                    if (emb.size != normEmb.size) continue
                    val breed = cursor.getString(2).orEmpty()
                    var dist = cosineDistance(normEmb, normalize(emb))
                    if (detection.breedHint.isNotBlank() && breed.isNotBlank() &&
                        !detection.breedHint.equals(breed, ignoreCase = true)
                    ) {
                        dist += 0.12f
                    }
                    if (dist <= maxDistance && dist < bestDist) {
                        bestDist = dist
                        matchedPersonId = pId
                    }
                }
            }
        }

        db.beginTransaction()
        try {
            val resolvedPersonId = matchedPersonId ?: UUID.randomUUID().toString()
            if (matchedPersonId == null) {
                val pVals = ContentValues().apply {
                    put("id", resolvedPersonId)
                    put("name", "")
                    put("cover_media_uri", detection.mediaUri)
                    put("is_hidden", 0)
                    put("is_pet", 1)
                    put("entity_type", "pet")
                    put("pet_species", detection.species.label)
                    put("auto_detected_pet", 1)
                    put("pet_confidence", detection.confidence)
                    put("allow_recognition", 1)
                    put("allow_memories", 1)
                    put("allow_search", 1)
                    put("engine_id", engineId)
                    put("created_at", now)
                    put("updated_at", now)
                }
                db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
            } else {
                val updVals = ContentValues().apply {
                    put("is_pet", 1)
                    put("entity_type", "pet")
                    put("pet_species", detection.species.label)
                    put("auto_detected_pet", 1)
                    put("updated_at", now)
                }
                db.update("people", updVals, "id=?", arrayOf(resolvedPersonId))
            }

            val detVals = ContentValues().apply {
                put("id", "${engineId}#pet#${detection.mediaUri}#${detection.petIndex}")
                put("media_uri", detection.mediaUri)
                put("pet_index", detection.petIndex)
                put("person_id", resolvedPersonId)
                put("species", detection.species.label)
                put("breed_hint", detection.breedHint)
                put("confidence", detection.confidence)
                put("detection_source", detection.detectionSource)
                put("embedding", floatsToBytes(normEmb))
                put("embedding_dim", normEmb.size)
                put("box_left", detection.bounds.left)
                put("box_top", detection.bounds.top)
                put("box_right", detection.bounds.right)
                put("box_bottom", detection.bounds.bottom)
                put("engine_id", engineId)
                put("created_at", now)
            }
            db.insertWithOnConflict("pet_detections", null, detVals, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
            return resolvedPersonId
        } finally {
            db.endTransaction()
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
    }

    fun getPetDetectionsForPerson(
        personId: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<PetDetection> {
        val out = mutableListOf<PetDetection>()
        readableDatabase.rawQuery(
            """SELECT media_uri, pet_index, species, breed_hint, confidence, detection_source,
                      embedding, box_left, box_top, box_right, box_bottom
               FROM pet_detections WHERE person_id=? AND engine_id=?
               ORDER BY created_at DESC, rowid DESC""".trimIndent(),
            arrayOf(personId, engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val blob = if (c.isNull(6)) null else c.getBlob(6)
                out += PetDetection(
                    mediaUri = c.getString(0),
                    petIndex = c.getInt(1),
                    species = PetSpecies.fromLabel(c.getString(2)),
                    breedHint = c.getString(3).orEmpty(),
                    confidence = c.getFloat(4),
                    detectionSource = c.getString(5).orEmpty(),
                    visualEmbedding = blob?.let { bytesToFloats(it) } ?: FloatArray(0),
                    bounds = RectF(c.getFloat(7), c.getFloat(8), c.getFloat(9), c.getFloat(10))
                )
            }
        }
        return out
    }

    fun getPetDetectionsForMedia(
        mediaUri: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<PetDetection> {
        val out = mutableListOf<PetDetection>()
        readableDatabase.rawQuery(
            """SELECT media_uri, pet_index, species, breed_hint, confidence, detection_source,
                      embedding, box_left, box_top, box_right, box_bottom
               FROM pet_detections WHERE media_uri=? AND engine_id=?
               ORDER BY pet_index ASC""".trimIndent(),
            arrayOf(mediaUri, engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val blob = if (c.isNull(6)) null else c.getBlob(6)
                out += PetDetection(
                    mediaUri = c.getString(0),
                    petIndex = c.getInt(1),
                    species = PetSpecies.fromLabel(c.getString(2)),
                    breedHint = c.getString(3).orEmpty(),
                    confidence = c.getFloat(4),
                    detectionSource = c.getString(5).orEmpty(),
                    visualEmbedding = blob?.let { bytesToFloats(it) } ?: FloatArray(0),
                    bounds = RectF(c.getFloat(7), c.getFloat(8), c.getFloat(9), c.getFloat(10))
                )
            }
        }
        return out
    }

    // --- Video Face Track Persistence ---

    @Synchronized
    fun saveVideoFaceTracks(
        mediaUri: String,
        engineId: String,
        tracks: List<VideoFaceTrack>
    ) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        db.beginTransaction()
        try {
            db.delete("video_face_tracks", "media_uri=? AND engine_id=?", arrayOf(mediaUri, engineId))
            for (track in tracks) {
                val vals = ContentValues().apply {
                    put("id", track.trackId)
                    put("media_uri", mediaUri)
                    put("engine_id", engineId)
                    put("track_index", track.trackIndex)
                    if (track.associatedPersonId != null) put("person_id", track.associatedPersonId) else putNull("person_id")
                    if (track.associatedClusterId != null) put("cluster_id", track.associatedClusterId) else putNull("cluster_id")
                    put("start_time_ms", track.startTimeMs)
                    put("end_time_ms", track.endTimeMs)
                    put("best_frame_time_ms", track.bestFrameTimeMs)
                    put("frame_count", track.frameCount)
                    put("confidence", track.bestConfidence)
                    put("quality_score", track.bestQuality)
                    put("box_left", track.bestBounds.left)
                    put("box_top", track.bestBounds.top)
                    put("box_right", track.bestBounds.right)
                    put("box_bottom", track.bestBounds.bottom)
                    put("created_at", now)
                }
                db.insertWithOnConflict("video_face_tracks", null, vals, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getVideoFaceTracks(
        mediaUri: String,
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): List<VideoFaceTrack> {
        val out = mutableListOf<VideoFaceTrack>()
        readableDatabase.rawQuery(
            """SELECT id, track_index, person_id, cluster_id, start_time_ms, end_time_ms,
                      best_frame_time_ms, frame_count, confidence, quality_score,
                      box_left, box_top, box_right, box_bottom
               FROM video_face_tracks WHERE media_uri=? AND engine_id=?
               ORDER BY track_index ASC""".trimIndent(),
            arrayOf(mediaUri, engineId)
        ).use { c ->
            while (c.moveToNext()) {
                out += VideoFaceTrack(
                    trackId = c.getString(0),
                    trackIndex = c.getInt(1),
                    mediaUri = mediaUri,
                    startTimeMs = c.getLong(4),
                    endTimeMs = c.getLong(5),
                    bestFrameTimeMs = c.getLong(6),
                    frameCount = c.getInt(7),
                    bestBounds = RectF(c.getFloat(10), c.getFloat(11), c.getFloat(12), c.getFloat(13)),
                    bestConfidence = c.getFloat(8),
                    bestQuality = c.getFloat(9),
                    bestQualityMetrics = null,
                    consensusEmbedding = FloatArray(0),
                    associatedPersonId = if (c.isNull(2)) null else c.getString(2),
                    associatedClusterId = if (c.isNull(3)) null else c.getString(3)
                )
            }
        }
        return out
    }

    // --- Recognition Contextual Intelligence Metadata Helpers ---

    internal fun loadMediaRecognitionContexts(
        db: SQLiteDatabase,
        engineId: String
    ): Map<String, MediaRecognitionContext> {
        val out = HashMap<String, MediaRecognitionContext>()
        db.rawQuery(
            """SELECT media_uri, COALESCE(capture_time_ms, 0), latitude, longitude, COALESCE(is_video, 0)
               FROM indexed_media WHERE engine_id=?""".trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0) ?: continue
                val timeMs = c.getLong(1)
                val lat = if (c.isNull(2)) null else c.getDouble(2)
                val lon = if (c.isNull(3)) null else c.getDouble(3)
                val isVid = c.getInt(4) == 1
                if (timeMs > 0L || (lat != null && lon != null)) {
                    out[uri] = MediaRecognitionContext(uri, timeMs, lat, lon, isVid)
                }
            }
        }
        return out
    }

    private fun faceReferencesForPerson(
        db: SQLiteDatabase,
        personOrClusterId: String,
        engineId: String
    ): List<StoredFace> {
        val result = mutableListOf<StoredFace>()
        db.rawQuery(
            """SELECT media_uri, face_index, cluster_id, person_id,
                      box_left, box_top, box_right, box_bottom, detection_confidence,
                      quality_score, engine_id, model_version
               FROM faces
               WHERE (person_id=? OR cluster_id=?) AND engine_id=?""",
            arrayOf(personOrClusterId, personOrClusterId, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += StoredFace(
                    mediaUri = cursor.getString(0),
                    faceIndex = cursor.getInt(1),
                    clusterId = cursor.getString(2).orEmpty(),
                    embedding = FloatArray(0),
                    personId = if (cursor.isNull(3)) null else cursor.getString(3),
                    boxLeft = cursor.getFloat(4),
                    boxTop = cursor.getFloat(5),
                    boxRight = cursor.getFloat(6),
                    boxBottom = cursor.getFloat(7),
                    confidence = cursor.getFloat(8),
                    quality = cursor.getFloat(9),
                    engineId = cursor.getString(10).orEmpty(),
                    modelVersion = cursor.getString(11).orEmpty()
                )
            }
        }
        return result
    }

    private fun loadCandidateClusterContextForPerson(
        db: SQLiteDatabase,
        engineId: String,
        personId: String
    ): CandidateClusterContext? {
        val times = mutableListOf<Long>()
        val locs = mutableListOf<Pair<Double, Double>>()
        val uris = HashSet<String>()
        db.rawQuery(
            """SELECT f.media_uri, COALESCE(m.capture_time_ms, 0), m.latitude, m.longitude
               FROM faces f
               LEFT JOIN indexed_media m ON f.media_uri = m.media_uri AND m.engine_id = f.engine_id
               WHERE f.engine_id=? AND f.person_id=?""".trimIndent(),
            arrayOf(engineId, personId)
        ).use { c ->
            while (c.moveToNext()) {
                val uri = c.getString(0) ?: continue
                val ts = c.getLong(1)
                val lat = if (c.isNull(2)) null else c.getDouble(2)
                val lon = if (c.isNull(3)) null else c.getDouble(3)
                uris.add(uri)
                if (ts > 0L) times.add(ts)
                if (lat != null && lon != null && RecognitionContextScorer.isValidCoordinate(lat, lon)) {
                    locs.add(lat to lon)
                }
            }
        }
        if (uris.isEmpty()) return null
        return CandidateClusterContext(
            personId = personId,
            captureTimesMillis = times,
            locations = locs,
            mediaUris = uris
        )
    }

    internal fun loadCandidateClusterContexts(
        db: SQLiteDatabase,
        engineId: String
    ): Map<String, CandidateClusterContext> {
        val timesByPerson = HashMap<String, MutableList<Long>>()
        val locsByPerson = HashMap<String, MutableList<Pair<Double, Double>>>()
        val urisByPerson = HashMap<String, MutableSet<String>>()
        db.rawQuery(
            """SELECT f.person_id, f.media_uri, COALESCE(m.capture_time_ms, 0), m.latitude, m.longitude
               FROM faces f
               LEFT JOIN indexed_media m ON f.media_uri = m.media_uri AND m.engine_id = f.engine_id
               WHERE f.engine_id=? AND f.person_id IS NOT NULL""".trimIndent(),
            arrayOf(engineId)
        ).use { c ->
            while (c.moveToNext()) {
                val pId = c.getString(0) ?: continue
                val uri = c.getString(1) ?: continue
                val ts = c.getLong(2)
                val lat = if (c.isNull(3)) null else c.getDouble(3)
                val lon = if (c.isNull(4)) null else c.getDouble(4)
                urisByPerson.getOrPut(pId) { HashSet() }.add(uri)
                if (ts > 0L) timesByPerson.getOrPut(pId) { mutableListOf() }.add(ts)
                if (lat != null && lon != null && RecognitionContextScorer.isValidCoordinate(lat, lon)) {
                    locsByPerson.getOrPut(pId) { mutableListOf() }.add(lat to lon)
                }
            }
        }
        return urisByPerson.keys.associateWith { pId ->
            CandidateClusterContext(
                personId = pId,
                captureTimesMillis = timesByPerson[pId].orEmpty(),
                locations = locsByPerson[pId].orEmpty(),
                mediaUris = urisByPerson[pId].orEmpty()
            )
        }
    }

    // --- Persistent Correction History (Recoverable Across App Restarts) ---

    internal fun recordCorrectionHistory(
        db: SQLiteDatabase,
        engineId: String,
        actionType: CorrectionActionType,
        summary: String,
        payloadJson: String
    ): String {
        val id = UUID.randomUUID().toString()
        // Guard against Android SQLite 2MB CursorWindow limit on readback.
        if (payloadJson.length > 1_000_000) {
            return id
        }
        val vals = ContentValues().apply {
            put("id", id)
            put("engine_id", engineId)
            put("action_type", actionType.wireValue)
            put("summary", summary)
            put("payload_json", payloadJson)
            put("status", CorrectionHistoryEntry.STATUS_APPLIED)
            put("created_at", System.currentTimeMillis())
            putNull("reverted_at")
        }
        db.insertWithOnConflict("correction_history", null, vals, SQLiteDatabase.CONFLICT_REPLACE)
        // Keep history bounded to the most recent 50 entries per engine.
        runCatching {
            db.execSQL(
                """DELETE FROM correction_history
                   WHERE engine_id=? AND id NOT IN (
                       SELECT id FROM correction_history
                       WHERE engine_id=?
                       ORDER BY created_at DESC, rowid DESC
                       LIMIT 50
                   )""".trimIndent(),
                arrayOf(engineId, engineId)
            )
        }
        return id
    }

    fun getCorrectionHistory(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID,
        includeReverted: Boolean = false,
        limit: Int = 50
    ): List<CorrectionHistoryEntry> {
        val out = mutableListOf<CorrectionHistoryEntry>()
        val statusClause = if (includeReverted) "" else "AND status='${CorrectionHistoryEntry.STATUS_APPLIED}'"
        readableDatabase.rawQuery(
            """SELECT id, engine_id, action_type, summary, status, created_at, reverted_at
               FROM correction_history
               WHERE engine_id=? $statusClause
               ORDER BY created_at DESC, rowid DESC
               LIMIT ?""".trimIndent(),
            arrayOf(engineId, limit.coerceIn(1, 200).toString())
        ).use { c ->
            while (c.moveToNext()) {
                out += CorrectionHistoryEntry(
                    id = c.getString(0),
                    engineId = c.getString(1),
                    actionType = CorrectionActionType.fromWire(c.getString(2)),
                    summary = c.getString(3),
                    status = c.getString(4),
                    createdAt = c.getLong(5),
                    revertedAt = if (c.isNull(6)) null else c.getLong(6)
                )
            }
        }
        return out
    }

    fun getLatestRecoverableCorrection(
        engineId: String = BuffaloLFaceEngine.ENGINE_ID
    ): CorrectionHistoryEntry? = getCorrectionHistory(engineId, includeReverted = false, limit = 1).firstOrNull()

    /**
     * Recovers and reverses a persisted correction by ID, even after an app restart.
     */
    @Synchronized
    fun undoCorrectionById(correctionId: String): Boolean {
        if (correctionId.isBlank()) return false
        val db = writableDatabase
        var actionType: CorrectionActionType? = null
        var payloadJson: String? = null
        var status: String? = null
        db.rawQuery(
            "SELECT action_type, payload_json, status FROM correction_history WHERE id=?",
            arrayOf(correctionId)
        ).use { c ->
            if (c.moveToFirst()) {
                actionType = CorrectionActionType.fromWire(c.getString(0))
                payloadJson = c.getString(1)
                status = c.getString(2)
            }
        }
        if (actionType == null || payloadJson.isNullOrBlank() || status != CorrectionHistoryEntry.STATUS_APPLIED) {
            return false
        }

        val undone = when (actionType!!) {
            CorrectionActionType.MERGE_PEOPLE -> {
                val baseSnap = CorrectionHistoryCodec.decodeMergeSnapshot(payloadJson!!)
                val enrichedSnap = enrichMergeSnapshotFromPayload(baseSnap, payloadJson!!)
                val restored = undoMerge(enrichedSnap)
                if (restored) {
                    val sourceIds = (enrichedSnap.removedPeople.map { it.id } +
                        enrichedSnap.movedFaces.mapNotNull { it.personId }).distinct()
                    for (srcId in sourceIds) {
                        db.delete(
                            "face_feedback",
                            "feedback_type='MERGE_PEOPLE' AND source_id=? AND target_id=? AND engine_id=?",
                            arrayOf(srcId, enrichedSnap.targetPersonId, enrichedSnap.engineId)
                        )
                    }
                }
                restored
            }
            CorrectionActionType.RENAME_PERSON -> {
                val p = CorrectionHistoryCodec.decodeRenamePayload(payloadJson!!)
                val now = System.currentTimeMillis()
                db.beginTransaction()
                try {
                    val pVals = ContentValues().apply {
                        put("name", p.previousName)
                        put("updated_at", now)
                    }
                    db.update("people", pVals, "id=?", arrayOf(p.personId))
                    val cVals = ContentValues().apply {
                        put("display_name", p.previousName)
                        put("updated_at", now)
                    }
                    db.update("clusters", cVals, "person_id=?", arrayOf(p.personId))
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                true
            }
            CorrectionActionType.ASSIGN_FACES -> {
                val p = CorrectionHistoryCodec.decodeAssignFacesPayload(payloadJson!!)
                val removedPeople = decodeRestorablePeopleFromPayload(payloadJson!!)
                val restored = restoreFacesToPriorAssignments(
                    db = db,
                    priorFaces = p.previousFaces,
                    engineId = p.engineId,
                    removedPeople = removedPeople,
                    targetPersonIdToRecompute = p.targetPersonId
                )
                if (restored) {
                    for (face in p.previousFaces) {
                        val faceId = "${p.engineId}#${face.mediaUri}#${face.faceIndex}"
                        db.delete(
                            "face_feedback",
                            "feedback_type='ASSIGN_FACE_TO_PERSON' AND source_id=? AND target_id=? AND engine_id=?",
                            arrayOf(faceId, p.targetPersonId, p.engineId)
                        )
                    }
                }
                restored
            }
            CorrectionActionType.SPLIT_FACES -> {
                val p = CorrectionHistoryCodec.decodeSplitFacesPayload(payloadJson!!)
                val removedPeople = decodeRestorablePeopleFromPayload(payloadJson!!)
                val restored = restoreFacesToPriorAssignments(
                    db = db,
                    priorFaces = p.previousFaces,
                    engineId = p.engineId,
                    removedPeople = removedPeople
                )
                if (restored) {
                    for (face in p.previousFaces) {
                        val faceId = "${p.engineId}#${face.mediaUri}#${face.faceIndex}"
                        db.delete(
                            "face_feedback",
                            "feedback_type='ASSIGN_FACE_TO_PERSON' AND source_id=? AND target_id=? AND engine_id=?",
                            arrayOf(faceId, p.createdPersonId, p.engineId)
                        )
                        if (!face.personId.isNullOrBlank()) {
                            db.delete(
                                "face_feedback",
                                "feedback_type='REMOVE_FACE_FROM_PERSON' AND source_id=? AND target_id=? AND engine_id=?",
                                arrayOf(faceId, face.personId, p.engineId)
                            )
                        }
                    }
                    db.delete("clusters", "person_id=? AND engine_id=?", arrayOf(p.createdPersonId, p.engineId))
                    db.delete("people", "id=?", arrayOf(p.createdPersonId))
                }
                restored
            }
            CorrectionActionType.DISMISS_FACES -> {
                val p = CorrectionHistoryCodec.decodeDismissFacesPayload(payloadJson!!)
                val removedPeople = decodeRestorablePeopleFromPayload(payloadJson!!)
                restoreDismissedFaces(p.dismissedFaces, p.engineId, removedPeople) > 0
            }
            CorrectionActionType.UPDATE_PRIVACY -> {
                val p = CorrectionHistoryCodec.decodePrivacyPayload(payloadJson!!)
                setPersonPrivacy(
                    personId = p.personId,
                    allowRecognition = p.prevAllowRecognition,
                    allowMemories = p.prevAllowMemories,
                    allowSearch = p.prevAllowSearch,
                    recordHistory = false
                )
                true
            }
            CorrectionActionType.UPDATE_FACE_BOX -> {
                val p = CorrectionHistoryCodec.decodeFaceBoxPayload(payloadJson!!)
                val vals = ContentValues().apply {
                    put("box_left", p.prevLeft)
                    put("box_top", p.prevTop)
                    put("box_right", p.prevRight)
                    put("box_bottom", p.prevBottom)
                }
                db.update(
                    "faces",
                    vals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(p.mediaUri, p.faceIndex.toString(), p.engineId)
                ) > 0
            }
        }

        if (undone) {
            val markReverted = ContentValues().apply {
                put("status", CorrectionHistoryEntry.STATUS_REVERTED)
                put("reverted_at", System.currentTimeMillis())
            }
            db.update("correction_history", markReverted, "id=?", arrayOf(correctionId))
            clearPeopleMemoryCache()
            FaceStoreEvents.notifyAllUpdated()
        }
        return undone
    }

    @Synchronized
    fun undoLastCorrection(engineId: String = BuffaloLFaceEngine.ENGINE_ID): CorrectionHistoryEntry? {
        val latest = getLatestRecoverableCorrection(engineId) ?: return null
        return if (undoCorrectionById(latest.id)) latest else null
    }

    @Synchronized
    fun clearCorrectionHistory(engineId: String = BuffaloLFaceEngine.ENGINE_ID) {
        writableDatabase.delete("correction_history", "engine_id=?", arrayOf(engineId))
    }

    private fun restoreFacesToPriorAssignments(
        db: SQLiteDatabase,
        priorFaces: List<StoredFace>,
        engineId: String,
        removedPeople: List<RestorablePersonRecord> = emptyList(),
        targetPersonIdToRecompute: String? = null
    ): Boolean {
        if (priorFaces.isEmpty()) return false
        val now = System.currentTimeMillis()
        val affectedClusters = mutableMapOf<String, String>()
        db.beginTransaction()
        try {
            for (person in removedPeople) {
                upsertRestorablePerson(db, person, now)
            }
            for (face in priorFaces) {
                val origPersonId = face.personId
                val origClusterId = face.clusterId
                if (!origPersonId.isNullOrBlank()) {
                    val pVals = ContentValues().apply {
                        put("id", origPersonId)
                        put("name", "")
                        put("cover_media_uri", face.mediaUri)
                        put("engine_id", engineId)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("people", null, pVals, SQLiteDatabase.CONFLICT_IGNORE)
                }
                if (origClusterId.isNotBlank() && !origPersonId.isNullOrBlank()) {
                    val origPersonName = getPersonName(db, origPersonId)
                    val seedDim = if (face.embedding.isNotEmpty()) face.embedding.size else expectedEmbeddingDim(engineId)
                    val cVals = ContentValues().apply {
                        put("id", origClusterId)
                        put("person_id", origPersonId)
                        put("display_name", origPersonName)
                        put("centroid", floatsToBytes(face.embedding))
                        put("embedding_dim", seedDim)
                        put("engine_id", engineId)
                        put("model_version", face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION })
                        put("face_count", 1)
                        put("created_at", now)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("clusters", null, cVals, SQLiteDatabase.CONFLICT_IGNORE)
                    affectedClusters[origClusterId] = face.modelVersion.ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                }
                val fVals = ContentValues().apply {
                    if (origPersonId != null) put("person_id", origPersonId) else putNull("person_id")
                    if (origClusterId.isNotBlank()) put("cluster_id", origClusterId) else putNull("cluster_id")
                }
                db.update(
                    "faces",
                    fVals,
                    "media_uri=? AND face_index=? AND engine_id=?",
                    arrayOf(face.mediaUri, face.faceIndex.toString(), engineId)
                )
            }
            if (!targetPersonIdToRecompute.isNullOrBlank()) {
                db.rawQuery(
                    "SELECT id, model_version FROM clusters WHERE person_id=? AND engine_id=?",
                    arrayOf(targetPersonIdToRecompute, engineId)
                ).use { c ->
                    while (c.moveToNext()) {
                        val cid = c.getString(0) ?: continue
                        val mv = c.getString(1).orEmpty().ifBlank { BuffaloLFaceEngine.MODEL_VERSION }
                        affectedClusters[cid] = mv
                    }
                }
            }
            affectedClusters.forEach { (clusterId, mv) ->
                recomputeCentroid(db, clusterId, engineId, mv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return true
    }

    private fun readRestorablePersonRecord(
        db: SQLiteDatabase,
        personId: String
    ): RestorablePersonRecord? {
        return db.rawQuery(
            """SELECT id, name, cover_face_id, cover_media_uri, cover_face_index, is_hidden,
                      COALESCE(is_pinned, 0), COALESCE(is_me, 0), COALESCE(is_pet, 0),
                      COALESCE(entity_type, 'human'), COALESCE(pet_species, ''),
                      COALESCE(auto_detected_pet, 0), COALESCE(pet_confidence, 0.0),
                      COALESCE(show_less, 0), COALESCE(allow_recognition, 1),
                      COALESCE(allow_memories, 1), COALESCE(allow_search, 1),
                      COALESCE(relationship, ''), COALESCE(aliases, ''), COALESCE(birthday, ''),
                      engine_id, created_at
               FROM people WHERE id=?""".trimIndent(),
            arrayOf(personId)
        ).use { c ->
            if (!c.moveToFirst()) return@use null
            RestorablePersonRecord(
                id = c.getString(0),
                name = c.getString(1).orEmpty(),
                coverFaceId = if (c.isNull(2)) null else c.getString(2),
                coverMediaUri = if (c.isNull(3)) null else c.getString(3),
                isHidden = c.getInt(5) == 1,
                isPinned = c.getInt(6) == 1,
                isMe = c.getInt(7) == 1,
                isPet = c.getInt(8) == 1,
                entityType = c.getString(9).orEmpty().ifBlank { "human" },
                petSpecies = c.getString(10).orEmpty(),
                isAutoDetectedPet = c.getInt(11) == 1,
                petConfidence = c.getFloat(12),
                showLess = c.getInt(13) == 1,
                allowRecognition = c.getInt(14) == 1,
                allowMemories = c.getInt(15) == 1,
                allowSearch = c.getInt(16) == 1,
                relationship = c.getString(17).orEmpty(),
                aliases = c.getString(18).orEmpty(),
                birthday = c.getString(19).orEmpty(),
                engineId = c.getString(20).orEmpty(),
                createdAt = c.getLong(21),
                coverFaceIndex = if (c.isNull(4)) null else c.getInt(4)
            )
        }
    }

    private fun upsertRestorablePerson(
        db: SQLiteDatabase,
        person: RestorablePersonRecord,
        now: Long
    ) {
        val updateVals = ContentValues().apply {
            put("name", person.name)
            if (person.coverFaceId != null) put("cover_face_id", person.coverFaceId) else putNull("cover_face_id")
            if (person.coverMediaUri != null) put("cover_media_uri", person.coverMediaUri) else putNull("cover_media_uri")
            if (person.coverFaceIndex != null) put("cover_face_index", person.coverFaceIndex) else putNull("cover_face_index")
            put("is_hidden", if (person.isHidden) 1 else 0)
            put("is_pinned", if (person.isPinned) 1 else 0)
            put("is_me", if (person.isMe) 1 else 0)
            put("is_pet", if (person.isPet) 1 else 0)
            put("entity_type", person.entityType)
            put("pet_species", person.petSpecies)
            put("auto_detected_pet", if (person.isAutoDetectedPet) 1 else 0)
            put("pet_confidence", person.petConfidence)
            put("show_less", if (person.showLess) 1 else 0)
            put("allow_recognition", if (person.allowRecognition) 1 else 0)
            put("allow_memories", if (person.allowMemories) 1 else 0)
            put("allow_search", if (person.allowSearch) 1 else 0)
            put("relationship", person.relationship)
            put("aliases", person.aliases)
            put("birthday", person.birthday)
            put("engine_id", person.engineId)
            put("created_at", person.createdAt)
            put("updated_at", now)
        }
        val updated = db.update("people", updateVals, "id=?", arrayOf(person.id))
        if (updated == 0) {
            val insertVals = ContentValues(updateVals).apply {
                put("id", person.id)
            }
            db.insertWithOnConflict("people", null, insertVals, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    private fun encodeRestorablePeopleArray(people: List<RestorablePersonRecord>): JSONArray =
        JSONArray().apply {
            people.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("coverFaceId", p.coverFaceId ?: JSONObject.NULL)
                    put("coverMediaUri", p.coverMediaUri ?: JSONObject.NULL)
                    put("coverFaceIndex", p.coverFaceIndex ?: JSONObject.NULL)
                    put("isHidden", p.isHidden)
                    put("isPinned", p.isPinned)
                    put("isMe", p.isMe)
                    put("isPet", p.isPet)
                    put("entityType", p.entityType)
                    put("petSpecies", p.petSpecies)
                    put("isAutoDetectedPet", p.isAutoDetectedPet)
                    put("petConfidence", p.petConfidence.toDouble())
                    put("showLess", p.showLess)
                    put("allowRecognition", p.allowRecognition)
                    put("allowMemories", p.allowMemories)
                    put("allowSearch", p.allowSearch)
                    put("relationship", p.relationship)
                    put("aliases", p.aliases)
                    put("birthday", p.birthday)
                    put("engineId", p.engineId)
                    put("createdAt", p.createdAt)
                })
            }
        }

    private fun decodeRestorablePersonJson(obj: JSONObject): RestorablePersonRecord =
        RestorablePersonRecord(
            id = obj.getString("id"),
            name = obj.optString("name", ""),
            coverFaceId = obj.optString("coverFaceId").takeIf { it.isNotEmpty() && !obj.isNull("coverFaceId") },
            coverMediaUri = obj.optString("coverMediaUri").takeIf { it.isNotEmpty() && !obj.isNull("coverMediaUri") },
            isHidden = obj.optBoolean("isHidden", false),
            isPinned = obj.optBoolean("isPinned", false),
            isMe = obj.optBoolean("isMe", false),
            isPet = obj.optBoolean("isPet", false),
            entityType = obj.optString("entityType", "human"),
            petSpecies = obj.optString("petSpecies", ""),
            isAutoDetectedPet = obj.optBoolean("isAutoDetectedPet", false),
            petConfidence = obj.optDouble("petConfidence", 0.0).toFloat(),
            showLess = obj.optBoolean("showLess", false),
            allowRecognition = obj.optBoolean("allowRecognition", true),
            allowMemories = obj.optBoolean("allowMemories", true),
            allowSearch = obj.optBoolean("allowSearch", true),
            relationship = obj.optString("relationship", ""),
            aliases = obj.optString("aliases", ""),
            birthday = obj.optString("birthday", ""),
            engineId = obj.optString("engineId", BuffaloLFaceEngine.ENGINE_ID),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
            coverFaceIndex = if (obj.has("coverFaceIndex") && !obj.isNull("coverFaceIndex")) obj.optInt("coverFaceIndex") else null
        )

    private fun decodeRestorablePeopleFromPayload(
        payloadJson: String,
        key: String = "removedPeople"
    ): List<RestorablePersonRecord> {
        val root = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray(key) ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(decodeRestorablePersonJson(it)) }
            }
        }
    }

    private fun enrichMergeSnapshotFromPayload(
        base: MergeUndoSnapshot,
        payloadJson: String
    ): MergeUndoSnapshot {
        val root = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return base
        val peopleFromPayload = decodeRestorablePeopleFromPayload(payloadJson, "removedPeople")
        val tracksArr = root.optJSONArray("migratedVideoTracks")
        val tracks = if (tracksArr != null) {
            buildList {
                for (i in 0 until tracksArr.length()) {
                    val obj = tracksArr.optJSONObject(i) ?: continue
                    val trackId = obj.optString("trackId", "")
                    val prevPerson = obj.optString("previousPersonId", "")
                    if (trackId.isNotEmpty() && prevPerson.isNotEmpty()) {
                        val prevCluster = obj.optString("previousClusterId")
                            .takeIf { it.isNotEmpty() && !obj.isNull("previousClusterId") }
                        add(MigratedVideoTrackRef(trackId, prevPerson, prevCluster))
                    }
                }
            }
        } else {
            emptyList()
        }
        val petsArr = root.optJSONArray("migratedPetDetections")
        val pets = if (petsArr != null) {
            buildList {
                for (i in 0 until petsArr.length()) {
                    val obj = petsArr.optJSONObject(i) ?: continue
                    val detId = obj.optString("detectionId", "")
                    val prevPerson = obj.optString("previousPersonId", "")
                    if (detId.isNotEmpty() && prevPerson.isNotEmpty()) {
                        add(MigratedPetDetectionRef(detId, prevPerson))
                    }
                }
            }
        } else {
            emptyList()
        }
        return base.copy(
            removedPeople = if (peopleFromPayload.isNotEmpty()) peopleFromPayload else base.removedPeople,
            migratedVideoTracks = tracks,
            migratedPetDetections = pets
        )
    }

    private fun deleteMatchingDismissedBoxes(
        db: SQLiteDatabase,
        mediaUri: String,
        engineId: String,
        face: StoredFace,
        iouThreshold: Float = 0.45f
    ) {
        if (face.boxRight <= face.boxLeft || face.boxBottom <= face.boxTop) return
        val matchingIds = mutableListOf<String>()
        val areaA = (face.boxRight - face.boxLeft).coerceAtLeast(0f) *
            (face.boxBottom - face.boxTop).coerceAtLeast(0f)
        db.rawQuery(
            "SELECT id, box_left, box_top, box_right, box_bottom FROM dismissed_face_boxes WHERE media_uri=? AND engine_id=?",
            arrayOf(mediaUri, engineId)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val l = cursor.getFloat(1)
                val t = cursor.getFloat(2)
                val r = cursor.getFloat(3)
                val b = cursor.getFloat(4)
                val closeMatch = abs(l - face.boxLeft) <= 1e-2f &&
                    abs(t - face.boxTop) <= 1e-2f &&
                    abs(r - face.boxRight) <= 1e-2f &&
                    abs(b - face.boxBottom) <= 1e-2f
                if (closeMatch) {
                    matchingIds += id
                    continue
                }
                val interLeft = maxOf(face.boxLeft, l)
                val interTop = maxOf(face.boxTop, t)
                val interRight = minOf(face.boxRight, r)
                val interBottom = minOf(face.boxBottom, b)
                if (interRight > interLeft && interBottom > interTop) {
                    val interArea = (interRight - interLeft) * (interBottom - interTop)
                    val areaB = (r - l).coerceAtLeast(0f) * (b - t).coerceAtLeast(0f)
                    val unionArea = (areaA + areaB - interArea).coerceAtLeast(1e-5f)
                    if (interArea / unionArea >= iouThreshold) {
                        matchingIds += id
                    }
                }
            }
        }
        for (id in matchingIds) {
            db.delete("dismissed_face_boxes", "id=?", arrayOf(id))
        }
    }

    fun normalize(values: FloatArray): FloatArray = FaceVectorMath.normalize(values)
    fun cosineDistance(a: FloatArray, b: FloatArray): Float = FaceVectorMath.cosineDistance(a, b)
    fun floatsToBytes(values: FloatArray): ByteArray = FaceVectorMath.floatsToBytes(values)
    fun bytesToFloats(bytes: ByteArray): FloatArray = FaceVectorMath.bytesToFloats(bytes)

    companion object {
        const val DATABASE_NAME = FaceDbSchema.DATABASE_NAME
        const val DATABASE_VERSION = FaceDbSchema.DATABASE_VERSION

        @Volatile
        private var sharedInstance: FaceClusterStore? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun getInstance(context: Context): FaceClusterStore {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    current?.let { runCatching { it.close() } }
                    FaceClusterStore(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }

        fun resetInstanceForRestore() {
            synchronized(this) {
                sharedInstance?.let {
                    runCatching { it.clearPeopleMemoryCache() }
                    runCatching { it.close() }
                }
                sharedInstance = null
                sharedAppContext = null
            }
        }

        fun normalize(values: FloatArray): FloatArray = FaceVectorMath.normalize(values)
        fun cosineDistance(a: FloatArray, b: FloatArray): Float = FaceVectorMath.cosineDistance(a, b)
        fun floatsToBytes(values: FloatArray): ByteArray = FaceVectorMath.floatsToBytes(values)
        fun bytesToFloats(bytes: ByteArray): FloatArray = FaceVectorMath.bytesToFloats(bytes)
    }
}
