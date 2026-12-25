package com.amresalehin.emregallery.people.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Production-ready Ente-style Face Engine:
 * - Detector: YOLO5Face (yolov5n-face) with 5 facial keypoints.
 * - Aligner: 5-point similarity transform face alignment to 112x112 canonical template.
 * - Embedder: MobileFaceNet with dimension validation and L2 normalization.
 * - Quality: typed, versioned FaceQualityMetrics (blur, pose, size, confidence).
 */
class EnteFaceEngine private constructor(
    private val context: Context,
    private val detectorSession: OrtSession,
    private val embedderSession: OrtSession,
    private val detectionThreshold: Float = EnteFaceConstants.DEFAULT_DETECTION_CONFIDENCE
) : FaceEngine {

    override val engineId: String get() = EnteFaceConstants.ENGINE_ID
    override val modelVersion: String get() = EnteFaceConstants.MODEL_VERSION
    override val embeddingDimension: Int get() = embedder.actualDimension
    override val formatVersion: Int get() = EnteFaceConstants.FORMAT_VERSION

    private val sessionLock = ReentrantReadWriteLock()
    @Volatile private var closed = false

    private val detector = EnteFaceDetector(detectorSession, detectionThreshold)
    private val embedder = EnteFaceEmbedder(embedderSession, EnteFaceConstants.EMBEDDING_DIMENSION)

    private data class DecodedImage(val bitmap: Bitmap, val origW: Int, val origH: Int)
    private val decodedCache = object : android.util.LruCache<Uri, DecodedImage>(4) {
        override fun entryRemoved(evicted: Boolean, key: Uri?, oldValue: DecodedImage?, newValue: DecodedImage?) {
            super.entryRemoved(evicted, key, oldValue, newValue)
            if (evicted && oldValue != null && oldValue !== newValue && !oldValue.bitmap.isRecycled) {
                oldValue.bitmap.recycle()
            }
        }
    }

    private fun getOrDecode(uri: Uri): DecodedImage? {
        synchronized(decodedCache) {
            val cached = decodedCache.get(uri)
            if (cached != null && !cached.bitmap.isRecycled) {
                return cached
            }
        }
        val img = decodeOrientedImage(uri) ?: return null
        synchronized(decodedCache) {
            decodedCache.put(uri, img)
        }
        return img
    }

    private fun releaseDecoded(uri: Uri) {
        synchronized(decodedCache) {
            decodedCache.remove(uri)
        }
    }

    override fun detectFaces(uri: Uri): List<RawFaceDetection> = sessionLock.read {
        check(!closed) { "EnteFaceEngine has been closed." }
        val decoded = getOrDecode(uri)
            ?: error("Could not decode image at URI: $uri")
        val detections = detector.detect(decoded.bitmap)
        val scaleX = decoded.origW.toFloat() / decoded.bitmap.width.toFloat().coerceAtLeast(1f)
        val scaleY = decoded.origH.toFloat() / decoded.bitmap.height.toFloat().coerceAtLeast(1f)

        val filtered = detections.filter {
            val w = it.bounds.width() * scaleX
            val h = it.bounds.height() * scaleY
            w >= EnteFaceConstants.MIN_FACE_SIZE && h >= EnteFaceConstants.MIN_FACE_SIZE
        }

        filtered.mapIndexed { index, det ->
            val origBounds = RectF(
                det.bounds.left * scaleX,
                det.bounds.top * scaleY,
                det.bounds.right * scaleX,
                det.bounds.bottom * scaleY
            )
            val origLandmarks = FloatArray(det.landmarks.size)
            for (k in 0 until det.landmarks.size / 2) {
                origLandmarks[k * 2] = det.landmarks[k * 2] * scaleX
                origLandmarks[k * 2 + 1] = det.landmarks[k * 2 + 1] * scaleY
            }
            RawFaceDetection(index, origBounds, origLandmarks, det.score)
        }
    }

    override fun embedFaces(uri: Uri, detections: List<RawFaceDetection>): List<DetectedFaceEmbedding> = sessionLock.read {
        check(!closed) { "EnteFaceEngine has been closed." }
        if (detections.isEmpty()) {
            releaseDecoded(uri)
            return@read emptyList()
        }
        val decoded = getOrDecode(uri)
            ?: error("Could not decode image at URI: $uri")
        try {
            val bitmap = decoded.bitmap
            val scaleDownX = bitmap.width.toFloat() / decoded.origW.toFloat().coerceAtLeast(1f)
            val scaleDownY = bitmap.height.toFloat() / decoded.origH.toFloat().coerceAtLeast(1f)

            val results = ArrayList<DetectedFaceEmbedding>()
            for (det in detections) {
                if (det.bounds.width() < EnteFaceConstants.MIN_FACE_SIZE ||
                    det.bounds.height() < EnteFaceConstants.MIN_FACE_SIZE
                ) {
                    continue
                }
                val localBounds = RectF(
                    det.bounds.left * scaleDownX,
                    det.bounds.top * scaleDownY,
                    det.bounds.right * scaleDownX,
                    det.bounds.bottom * scaleDownY
                )
                val rawLm = det.landmarks
                val localLandmarks = if (rawLm != null && rawLm.size >= 10) {
                    FloatArray(rawLm.size) { i ->
                        if (i % 2 == 0) rawLm[i] * scaleDownX else rawLm[i] * scaleDownY
                    }
                } else {
                    floatArrayOf(
                        localBounds.left + localBounds.width() * 0.32f, localBounds.top + localBounds.height() * 0.38f,
                        localBounds.left + localBounds.width() * 0.68f, localBounds.top + localBounds.height() * 0.38f,
                        localBounds.centerX(), localBounds.top + localBounds.height() * 0.56f,
                        localBounds.left + localBounds.width() * 0.38f, localBounds.top + localBounds.height() * 0.73f,
                        localBounds.left + localBounds.width() * 0.62f, localBounds.top + localBounds.height() * 0.73f
                    )
                }

                val alignedFace = EnteFaceAligner.align(bitmap, localLandmarks, localBounds)
                try {
                    val embedding = embedder.infer(alignedFace)
                    val laplacian = FaceQualityMetrics.calculateLaplacianVariance(alignedFace)
                    val metrics = FaceQualityMetrics.compute(
                        boundsWidth = det.bounds.width(),
                        boundsHeight = det.bounds.height(),
                        imageWidth = decoded.origW,
                        imageHeight = decoded.origH,
                        confidence = det.score,
                        landmarks = det.landmarks,
                        laplacianVariance = laplacian
                    )

                    results.add(
                        DetectedFaceEmbedding(
                            faceIndex = det.faceIndex,
                            bounds = RectF(det.bounds),
                            embedding = embedding,
                            score = det.score,
                            quality = metrics.overallQuality,
                            qualityMetrics = metrics
                        )
                    )
                } finally {
                    alignedFace.recycle()
                }
            }
            results
        } finally {
            releaseDecoded(uri)
        }
    }

    override fun embed(uri: Uri): List<DetectedFaceEmbedding> {
        val detections = detectFaces(uri)
        if (detections.isEmpty()) {
            releaseDecoded(uri)
            return emptyList()
        }
        return embedFaces(uri, detections)
    }

    override fun embedBitmap(bitmap: Bitmap): List<DetectedFaceEmbedding> = sessionLock.read {
        check(!closed) { "EnteFaceEngine has been closed." }
        val detections = detector.detect(bitmap)
        val results = ArrayList<DetectedFaceEmbedding>()

        val valid = detections.filter {
            it.bounds.width() >= EnteFaceConstants.MIN_FACE_SIZE &&
            it.bounds.height() >= EnteFaceConstants.MIN_FACE_SIZE
        }

        for ((index, det) in valid.withIndex()) {
            val alignedFace = EnteFaceAligner.align(bitmap, det.landmarks, det.bounds)
            try {
                val embedding = embedder.infer(alignedFace)
                val laplacian = FaceQualityMetrics.calculateLaplacianVariance(alignedFace)
                val metrics = FaceQualityMetrics.compute(
                    boundsWidth = det.bounds.width(),
                    boundsHeight = det.bounds.height(),
                    imageWidth = bitmap.width,
                    imageHeight = bitmap.height,
                    confidence = det.score,
                    landmarks = det.landmarks,
                    laplacianVariance = laplacian
                )

                results.add(
                    DetectedFaceEmbedding(
                        faceIndex = index,
                        bounds = RectF(det.bounds),
                        embedding = embedding,
                        score = det.score,
                        quality = metrics.overallQuality,
                        qualityMetrics = metrics
                    )
                )
            } finally {
                alignedFace.recycle()
            }
        }
        results
    }

    private fun decodeOrientedImage(uri: Uri, maxDimension: Int = 1600): DecodedImage? {
        val result = FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension) ?: return null
        return DecodedImage(result.bitmap, result.originalWidth, result.originalHeight)
    }

    override fun close() {
        sessionLock.write {
            if (closed) return@write
            closed = true
            synchronized(decodedCache) {
                val snapshot = decodedCache.snapshot()
                decodedCache.evictAll()
                for ((_, img) in snapshot) {
                    if (!img.bitmap.isRecycled) img.bitmap.recycle()
                }
            }
            runCatching { detectorSession.close() }
            runCatching { embedderSession.close() }
        }
    }

    companion object {
        fun open(
            context: Context,
            detectionThreshold: Float = EnteFaceConstants.DEFAULT_DETECTION_CONFIDENCE
        ): EnteFaceEngine {
            if (!EnteFaceModelManager.isInstalled(context)) {
                EnteFaceModelManager.installFromAssetsIfPresent(context)
            }
            check(EnteFaceModelManager.isInstalled(context)) {
                "Ente face models are not installed. Please download or install them first."
            }

            val modelDir = EnteFaceModelManager.getModelDir(context)
            val detectorFile = File(modelDir, EnteFaceConstants.DETECTOR_FILENAME)
            val embedderFile = File(modelDir, EnteFaceConstants.EMBEDDER_FILENAME)

            val env = OrtEnvironment.getEnvironment()
            return OrtSession.SessionOptions().use { sessionOptions ->
                sessionOptions.setIntraOpNumThreads(2)
                sessionOptions.setInterOpNumThreads(1)
                sessionOptions.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                val detectorSession = env.createSession(detectorFile.absolutePath, sessionOptions)
                try {
                    val embedderSession = env.createSession(embedderFile.absolutePath, sessionOptions)
                    EnteFaceEngine(
                        context.applicationContext,
                        detectorSession,
                        embedderSession,
                        detectionThreshold
                    )
                } catch (t: Throwable) {
                    detectorSession.close()
                    throw t
                }
            }
        }
    }
}
