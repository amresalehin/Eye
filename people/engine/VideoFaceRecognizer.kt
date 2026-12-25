package com.amresalehin.emregallery.people.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CancellationException
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import com.amresalehin.emregallery.people.data.EmbeddingProvenance
import com.amresalehin.emregallery.people.data.FaceClusterStore

/**
 * Adaptive frame sampling policy for video face recognition.
 */
object VideoFrameSamplingPolicy {

    const val MAX_SAMPLED_FRAMES = 24
    const val MIN_SAMPLED_FRAMES = 2
    const val MAX_FRAME_DIMENSION = 960

    /**
     * Computes deterministic frame sample timestamps in microseconds for a video of [durationMillis].
     */
    fun sampleTimestampsMicros(
        durationMillis: Long,
        maxFrames: Int = MAX_SAMPLED_FRAMES
    ): List<Long> {
        val safeMax = maxFrames.coerceIn(1, 48)
        if (durationMillis <= 0L) {
            return listOf(500_000L)
        }
        val durationUs = durationMillis * 1000L
        if (durationMillis <= 1500L) {
            return listOf((durationUs / 2L).coerceAtLeast(0L))
        }

        val intervalMs = when {
            durationMillis <= 5_000L -> 1_000L
            durationMillis <= 30_000L -> 2_000L
            durationMillis <= 120_000L -> 4_000L
            else -> max(5_000L, durationMillis / safeMax)
        }

        val desiredCount = ((durationMillis / intervalMs).toInt() + 1)
            .coerceIn(MIN_SAMPLED_FRAMES, safeMax)

        // Avoid sampling exact 0ms (often black fade-in) or exact end (often black fade-out).
        val startMs = min(500L, durationMillis / 10L)
        val endMs = max(startMs, durationMillis - min(500L, durationMillis / 10L))
        if (desiredCount == 1 || endMs <= startMs) {
            return listOf(((startMs + endMs) / 2L) * 1000L)
        }

        val stepMs = (endMs - startMs).toDouble() / (desiredCount - 1).toDouble()
        return (0 until desiredCount).map { i ->
            val tMs = (startMs + i * stepMs).roundToLong().coerceIn(0L, durationMillis)
            tMs * 1000L
        }.distinct()
    }
}

/**
 * A single face detection observed on a specific sampled video frame.
 */
data class VideoFrameFaceObservation(
    val timestampMs: Long,
    val bounds: RectF,
    val embedding: FloatArray,
    val confidence: Float = 1.0f,
    val quality: Float = 1.0f,
    val qualityMetrics: FaceQualityMetrics? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VideoFrameFaceObservation) return false
        return timestampMs == other.timestampMs &&
            bounds == other.bounds &&
            embedding.contentEquals(other.embedding) &&
            confidence == other.confidence &&
            quality == other.quality
    }

    override fun hashCode(): Int {
        var result = timestampMs.hashCode()
        result = 31 * result + bounds.hashCode()
        result = 31 * result + embedding.contentHashCode()
        result = 31 * result + confidence.hashCode()
        result = 31 * result + quality.hashCode()
        return result
    }
}

data class VideoSampledFrameDetections(
    val timestampMs: Long,
    val frameWidth: Int,
    val frameHeight: Int,
    val faces: List<VideoFrameFaceObservation>
)

/**
 * A tracked face appearance across one or more sampled frames of a video.
 */
data class VideoFaceTrack(
    val trackId: String,
    val trackIndex: Int,
    val mediaUri: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val bestFrameTimeMs: Long,
    val frameCount: Int,
    val bestBounds: RectF,
    val bestConfidence: Float,
    val bestQuality: Float,
    val bestQualityMetrics: FaceQualityMetrics?,
    val consensusEmbedding: FloatArray,
    val associatedPersonId: String? = null,
    val associatedClusterId: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VideoFaceTrack) return false
        return trackId == other.trackId &&
            trackIndex == other.trackIndex &&
            mediaUri == other.mediaUri &&
            startTimeMs == other.startTimeMs &&
            endTimeMs == other.endTimeMs &&
            frameCount == other.frameCount &&
            consensusEmbedding.contentEquals(other.consensusEmbedding) &&
            associatedPersonId == other.associatedPersonId
    }

    override fun hashCode(): Int {
        var result = trackId.hashCode()
        result = 31 * result + trackIndex
        result = 31 * result + mediaUri.hashCode()
        result = 31 * result + startTimeMs.hashCode()
        result = 31 * result + endTimeMs.hashCode()
        result = 31 * result + frameCount
        result = 31 * result + consensusEmbedding.contentHashCode()
        result = 31 * result + (associatedPersonId?.hashCode() ?: 0)
        return result
    }
}

/**
 * Spatial + Embedding Multi-Frame Face Tracker.
 *
 * Links face observations across sampled video frames into coherent tracks using
 * greedy bipartite assignment over combined embedding distance and motion-tolerant
 * spatial proximity, then computes a quality-weighted consensus embedding per track.
 */
object VideoFaceTracker {

    const val DEFAULT_MAX_GAP_MS = 6_000L
    const val DEFAULT_EMBEDDING_TRACK_DISTANCE = 0.52f
    const val DEFAULT_SAME_VIDEO_REID_DISTANCE = 0.45f

    private class MutableTrack(
        val id: String = UUID.randomUUID().toString(),
        val observations: MutableList<VideoFrameFaceObservation> = mutableListOf(),
        var lastTimestampMs: Long = 0L,
        var lastBounds: RectF = RectF(),
        var centroid: FloatArray = FloatArray(0)
    ) {
        fun append(obs: VideoFrameFaceObservation) {
            val norm = FaceClusterStore.normalize(obs.embedding)
            observations.add(obs.copy(embedding = norm))
            lastTimestampMs = obs.timestampMs
            lastBounds = RectF(obs.bounds)
            centroid = computeWeightedConsensus(observations)
        }
    }

    /**
     * Tracks faces across chronologically ordered [frames] and merges re-appearing tracks
     * of the same individual within the same video into consolidated [VideoFaceTrack]s.
     */
    fun buildTracks(
        mediaUri: String,
        frames: List<VideoSampledFrameDetections>,
        maxGapMs: Long = DEFAULT_MAX_GAP_MS,
        trackEmbeddingDistance: Float = DEFAULT_EMBEDDING_TRACK_DISTANCE,
        reIdEmbeddingDistance: Float = DEFAULT_SAME_VIDEO_REID_DISTANCE
    ): List<VideoFaceTrack> {
        if (frames.isEmpty()) return emptyList()
        val orderedFrames = frames.sortedBy { it.timestampMs }
        val activeTracks = mutableListOf<MutableTrack>()
        val closedTracks = mutableListOf<MutableTrack>()

        for (frame in orderedFrames) {
            val frameW = frame.frameWidth.coerceAtLeast(1).toFloat()
            val frameH = frame.frameHeight.coerceAtLeast(1).toFloat()
            val diag = hypot(frameW.toDouble(), frameH.toDouble()).toFloat().coerceAtLeast(1f)

            // Retire tracks that have been unseen longer than maxGapMs.
            val stillActive = mutableListOf<MutableTrack>()
            for (t in activeTracks) {
                if (frame.timestampMs - t.lastTimestampMs > maxGapMs) {
                    closedTracks += t
                } else {
                    stillActive += t
                }
            }
            activeTracks.clear()
            activeTracks.addAll(stillActive)

            if (frame.faces.isEmpty()) continue

            // Score all valid (track, observation) pairs for greedy bipartite matching.
            data class MatchCandidate(val trackIdx: Int, val obsIdx: Int, val cost: Float)
            val candidates = mutableListOf<MatchCandidate>()

            for (tIdx in activeTracks.indices) {
                val track = activeTracks[tIdx]
                val dtSec = ((frame.timestampMs - track.lastTimestampMs).coerceAtLeast(0L) / 1000f)
                val maxAllowedCenterShift = (0.18f + 0.08f * dtSec).coerceAtMost(0.55f)

                for (oIdx in frame.faces.indices) {
                    val obs = frame.faces[oIdx]
                    if (obs.embedding.size != track.centroid.size) continue
                    if (!obs.embedding.all { it.isFinite() }) continue
                    val normObs = FaceClusterStore.normalize(obs.embedding)
                    val embDist = FaceClusterStore.cosineDistance(normObs, track.centroid)
                    if (!embDist.isFinite() || embDist > trackEmbeddingDistance) continue

                    val iou = computeIoU(track.lastBounds, obs.bounds)
                    val centerDist = hypot(
                        (track.lastBounds.centerX() - obs.bounds.centerX()).toDouble(),
                        (track.lastBounds.centerY() - obs.bounds.centerY()).toDouble()
                    ).toFloat() / diag

                    // Allow match if spatially plausible OR embedding is very confident.
                    val spatiallyPlausible = iou >= 0.12f || centerDist <= maxAllowedCenterShift
                    val strongIdentityMatch = embDist <= trackEmbeddingDistance * 0.65f
                    if (!spatiallyPlausible && !strongIdentityMatch) continue

                    val spatialCost = (1f - iou).coerceIn(0f, 1f) * 0.25f + centerDist.coerceIn(0f, 1f) * 0.15f
                    val totalCost = embDist * 0.75f + spatialCost * 0.25f
                    candidates += MatchCandidate(tIdx, oIdx, totalCost)
                }
            }

            candidates.sortBy { it.cost }
            val matchedTracks = HashSet<Int>()
            val matchedObs = HashSet<Int>()
            for (c in candidates) {
                if (c.trackIdx in matchedTracks || c.obsIdx in matchedObs) continue
                activeTracks[c.trackIdx].append(frame.faces[c.obsIdx])
                matchedTracks += c.trackIdx
                matchedObs += c.obsIdx
            }

            // Start new tracks for unmatched detections.
            for (oIdx in frame.faces.indices) {
                if (oIdx in matchedObs) continue
                val newTrack = MutableTrack()
                newTrack.append(frame.faces[oIdx])
                activeTracks += newTrack
            }
        }

        val allTracks = (closedTracks + activeTracks).filter { it.observations.isNotEmpty() }
        if (allTracks.isEmpty()) return emptyList()

        // Re-identify tracks of the same person who exited and re-entered the frame later in the video.
        val consolidated = mutableListOf<MutableTrack>()
        for (track in allTracks.sortedBy { it.observations.first().timestampMs }) {
            var bestMergeTarget: MutableTrack? = null
            var bestDist = Float.POSITIVE_INFINITY
            for (existing in consolidated) {
                if (existing.centroid.size != track.centroid.size) continue
                // Never merge two tracks that co-occur at the exact same timestamp (different people in frame).
                val overlappingTimestamps = existing.observations.any { eObs ->
                    track.observations.any { tObs -> abs(eObs.timestampMs - tObs.timestampMs) <= 250L }
                }
                if (overlappingTimestamps) continue
                val dist = FaceClusterStore.cosineDistance(track.centroid, existing.centroid)
                if (dist <= reIdEmbeddingDistance && dist < bestDist) {
                    bestDist = dist
                    bestMergeTarget = existing
                }
            }
            if (bestMergeTarget != null) {
                for (obs in track.observations) {
                    bestMergeTarget.observations.add(obs)
                }
                bestMergeTarget.observations.sortBy { it.timestampMs }
                bestMergeTarget.centroid = computeWeightedConsensus(bestMergeTarget.observations)
            } else {
                consolidated += track
            }
        }

        return consolidated.mapIndexed { idx, track ->
            val bestObs = track.observations.maxWithOrNull(
                compareBy<VideoFrameFaceObservation> { it.quality }.thenBy { it.confidence }
            ) ?: track.observations.first()
            VideoFaceTrack(
                trackId = track.id,
                trackIndex = idx,
                mediaUri = mediaUri,
                startTimeMs = track.observations.minOf { it.timestampMs },
                endTimeMs = track.observations.maxOf { it.timestampMs },
                bestFrameTimeMs = bestObs.timestampMs,
                frameCount = track.observations.size,
                bestBounds = RectF(bestObs.bounds),
                bestConfidence = bestObs.confidence,
                bestQuality = bestObs.quality,
                bestQualityMetrics = bestObs.qualityMetrics,
                consensusEmbedding = track.centroid
            )
        }
    }

    internal fun computeWeightedConsensus(observations: List<VideoFrameFaceObservation>): FloatArray {
        if (observations.isEmpty()) return FloatArray(0)
        val dim = observations.first().embedding.size
        val sum = FloatArray(dim)
        for (obs in observations) {
            if (obs.embedding.size != dim || !obs.embedding.all { it.isFinite() }) continue
            val safeQ = if (obs.quality.isFinite()) obs.quality.coerceIn(0f, 1f) else 0.5f
            val safeC = if (obs.confidence.isFinite()) obs.confidence.coerceIn(0f, 1f) else 0.5f
            val weight = (0.35f + 0.65f * safeQ) * (0.5f + 0.5f * safeC)
            for (i in 0 until dim) {
                sum[i] += obs.embedding[i] * weight
            }
        }
        return FaceClusterStore.normalize(sum)
    }

    private fun computeIoU(a: RectF, b: RectF): Float {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return 0f
        val interArea = (interRight - interLeft) * (interBottom - interTop)
        val areaA = a.width().coerceAtLeast(0f) * a.height().coerceAtLeast(0f)
        val areaB = b.width().coerceAtLeast(0f) * b.height().coerceAtLeast(0f)
        val unionArea = (areaA + areaB - interArea).coerceAtLeast(1e-5f)
        return (interArea / unionArea).coerceIn(0f, 1f)
    }
}

/**
 * End-to-end video recognition orchestrator:
 * 1. Adaptive frame sampling via [MediaMetadataRetriever]
 * 2. Multi-frame face tracking via [VideoFaceTracker]
 * 3. Track-level identity association into [FaceClusterStore] (persisting both
 *    `video_face_tracks` and representative track observations in `faces`).
 */
object VideoFaceRecognizer {

    /**
     * Samples frames from [videoUri], detects & embeds faces via [engine], tracks identities
     * across frames, and associates each track with a person/cluster in [store].
     */
    fun recognizeVideo(
        context: Context,
        videoUri: String,
        durationMillis: Long,
        engine: FaceEngine,
        store: FaceClusterStore,
        provenance: EmbeddingProvenance,
        maxDistance: Float,
        mediaContext: MediaRecognitionContext? = null,
        useRawObservations: Boolean = false,
        replaceExisting: Boolean = false
    ): List<VideoFaceTrack> {
        val parsedUri = Uri.parse(videoUri)
        val sampledFrames = sampleFramesWithDetections(
            context = context,
            videoUri = parsedUri,
            fallbackDurationMillis = durationMillis,
            engine = engine
        )
        return trackAndAssociate(
            mediaUri = videoUri,
            frames = sampledFrames,
            store = store,
            provenance = provenance,
            maxDistance = maxDistance,
            mediaContext = mediaContext,
            useRawObservations = useRawObservations,
            replaceExisting = replaceExisting
        )
    }

    /**
     * Pure tracking + store association pipeline (callable directly in unit tests without codecs).
     */
    fun trackAndAssociate(
        mediaUri: String,
        frames: List<VideoSampledFrameDetections>,
        store: FaceClusterStore,
        provenance: EmbeddingProvenance,
        maxDistance: Float,
        mediaContext: MediaRecognitionContext? = null,
        useRawObservations: Boolean = false,
        replaceExisting: Boolean = false
    ): List<VideoFaceTrack> {
        val tracks = VideoFaceTracker.buildTracks(
            mediaUri = mediaUri,
            frames = frames,
            reIdEmbeddingDistance = maxOf(
                VideoFaceTracker.DEFAULT_SAME_VIDEO_REID_DISTANCE,
                maxDistance * 0.85f
            )
        )
        if (tracks.isEmpty()) return emptyList()

        val associatedTracks = mutableListOf<VideoFaceTrack>()
        val seenPersonTrackIndex = HashMap<String, Int>()
        for (track in tracks) {
            if (store.isFaceBoxDismissed(mediaUri, track.bestBounds, provenance.engineId)) {
                continue
            }
            var clusterId: String? = null
            var personId: String? = null
            if (useRawObservations) {
                store.addRawFaceObservation(
                    mediaUri = mediaUri,
                    faceIndex = track.trackIndex,
                    rawEmbedding = track.consensusEmbedding,
                    bounds = track.bestBounds,
                    confidence = track.bestConfidence,
                    quality = track.bestQuality,
                    provenance = provenance,
                    qualityMetrics = track.bestQualityMetrics
                )
            } else {
                clusterId = store.addFace(
                    mediaUri = mediaUri,
                    faceIndex = track.trackIndex,
                    rawEmbedding = track.consensusEmbedding,
                    maxDistance = maxDistance,
                    bounds = track.bestBounds,
                    confidence = track.bestConfidence,
                    quality = track.bestQuality,
                    provenance = provenance,
                    qualityMetrics = track.bestQualityMetrics,
                    mediaContext = mediaContext?.copy(isVideo = true),
                    replaceExisting = replaceExisting
                )
                personId = store.facesForMedia(mediaUri, provenance.engineId)
                    .firstOrNull { it.faceIndex == track.trackIndex }
                    ?.personId
            }
            val resolvedTrack = track.copy(
                associatedPersonId = personId,
                associatedClusterId = clusterId
            )
            if (personId != null && personId in seenPersonTrackIndex) {
                // Same person was already identified in an earlier track of this video:
                // keep the higher-quality representative track and skip leaving duplicate face skeletons.
                val existingPos = seenPersonTrackIndex[personId]!!
                val existing = associatedTracks[existingPos]
                if (resolvedTrack.bestQuality > existing.bestQuality) {
                    associatedTracks[existingPos] = resolvedTrack.copy(
                        startTimeMs = min(existing.startTimeMs, resolvedTrack.startTimeMs),
                        endTimeMs = max(existing.endTimeMs, resolvedTrack.endTimeMs),
                        frameCount = existing.frameCount + resolvedTrack.frameCount
                    )
                } else {
                    associatedTracks[existingPos] = existing.copy(
                        startTimeMs = min(existing.startTimeMs, resolvedTrack.startTimeMs),
                        endTimeMs = max(existing.endTimeMs, resolvedTrack.endTimeMs),
                        frameCount = existing.frameCount + resolvedTrack.frameCount
                    )
                }
            } else {
                if (personId != null) {
                    seenPersonTrackIndex[personId] = associatedTracks.size
                }
                associatedTracks += resolvedTrack
            }
        }

        store.saveVideoFaceTracks(mediaUri, provenance.engineId, associatedTracks)
        return associatedTracks
    }

    private fun sampleFramesWithDetections(
        context: Context,
        videoUri: Uri,
        fallbackDurationMillis: Long,
        engine: FaceEngine
    ): List<VideoSampledFrameDetections> {
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<VideoSampledFrameDetections>()
        try {
            retriever.setDataSource(context, videoUri)
            val metaDuration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?: fallbackDurationMillis
            val timestampsUs = VideoFrameSamplingPolicy.sampleTimestampsMicros(metaDuration)

            for (tsUs in timestampsUs) {
                if (Thread.currentThread().isInterrupted) throw CancellationException("Video face sampling cancelled")
                val frame: Bitmap = extractScaledFrame(retriever, tsUs) ?: continue
                try {
                    val detections = engine.embedBitmap(frame)
                    if (detections.isNotEmpty()) {
                        val obs = detections.map { det ->
                            VideoFrameFaceObservation(
                                timestampMs = tsUs / 1000L,
                                bounds = RectF(det.bounds),
                                embedding = det.embedding,
                                confidence = det.score,
                                quality = det.quality,
                                qualityMetrics = det.qualityMetrics
                            )
                        }
                        frames += VideoSampledFrameDetections(
                            timestampMs = tsUs / 1000L,
                            frameWidth = frame.width,
                            frameHeight = frame.height,
                            faces = obs
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Skip a bad/corrupt frame without aborting the remaining sampled frames.
                } finally {
                    if (!frame.isRecycled) frame.recycle()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Unreadable or unsupported codec returns whatever frames were successfully sampled.
        } finally {
            runCatching { retriever.release() }
        }
        return frames
    }

    private fun extractScaledFrame(retriever: MediaMetadataRetriever, timeUs: Long): Bitmap? {
        val raw = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    VideoFrameSamplingPolicy.MAX_FRAME_DIMENSION,
                    VideoFrameSamplingPolicy.MAX_FRAME_DIMENSION
                )
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        }.getOrNull() ?: return null
        if (raw.config == Bitmap.Config.ARGB_8888) return raw
        val converted = runCatching { raw.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        if (converted !== raw && !raw.isRecycled) {
            raw.recycle()
        }
        return converted
    }
}
