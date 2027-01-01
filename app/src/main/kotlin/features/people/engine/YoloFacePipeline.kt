package com.amresalehin.emre.people.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Constants for the lightweight on-device YOLOv5n-Face + MobileFaceNet pipeline.
 */
object YoloFaceConstants {
    const val ENGINE_ID = "yolo_mobilefacenet"
    const val DISPLAY_NAME = "YOLO v5"
    const val MODEL_VERSION = "yolov5face_mbf_v1"
    const val MODEL_SUBDIR = "yolo_face_models"
    const val DETECTOR_FILENAME = "yolov5n_face.onnx"
    const val EMBEDDER_FILENAME = "mobilefacenet.onnx"

    const val YOLO_INPUT_SIZE = 640
    const val FACE_INPUT_SIZE = 112
    const val IOU_THRESHOLD = 0.4f
    const val DEFAULT_DETECTION_CONFIDENCE = 0.50f
    const val MIN_QUALITY_FACE_SCORE = 0.80f
    const val LAPLACIAN_HARD_THRESHOLD = 10.0f
    const val REMOVE_SIDE_COLUMNS = 56
    const val MIN_FACE_SIZE_PX = 24f
    const val DEFAULT_RECOGNITION_DISTANCE = 0.55f
    const val DEFAULT_MIN_GROUP_FACES = 2

    val IDEAL_5_LANDMARKS = arrayOf(
        PointF(38.2946f, 51.6963f), // left eye
        PointF(73.5318f, 51.5014f), // right eye
        PointF(56.0252f, 71.7366f), // nose
        PointF(41.5493f, 92.3655f), // left mouth
        PointF(70.7299f, 92.2041f)  // right mouth
    )
}

enum class FaceDirection { LEFT, RIGHT, STRAIGHT }

data class RawFaceDetection(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val score: Float,
    val landmarks: List<PointF> = emptyList(),
    val embedding: FloatArray = FloatArray(0),
    val blurValue: Float = 10_000f,
    val isSideways: Boolean = false
) {
    constructor(faceIndex: Int, bounds: android.graphics.RectF) : this(
        left = bounds.left,
        top = bounds.top,
        right = bounds.right,
        bottom = bounds.bottom,
        score = 1f
    )

    val box: RectF get() = RectF(left, top, right, bottom)
    val isBadQuality: Boolean
        get() = blurValue < YoloFaceConstants.LAPLACIAN_HARD_THRESHOLD ||
            score < YoloFaceConstants.MIN_QUALITY_FACE_SCORE ||
            isSideways
}

data class DetailedDownloadProgress(
    val bytesReceived: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = 0L,
    val stage: String = "downloading"
) {
    val percentage: Int
        get() = if (totalBytes > 0) ((bytesReceived * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
}

interface FaceEngine : Closeable {
    val engineId: String
    val displayName: String
    val modelVersion: String
    fun detectAndEmbed(bitmap: Bitmap, minScore: Float = YoloFaceConstants.DEFAULT_DETECTION_CONFIDENCE): List<RawFaceDetection>
    fun embedManualCrop(bitmap: Bitmap, box: RectF): FloatArray?
    fun embedFaces(
        @Suppress("UNUSED_PARAMETER") imageUri: android.net.Uri,
        detections: List<RawFaceDetection>
    ): List<RawFaceDetection> = detections
}

data class FaceClusteringStrategyInfo(
    val strategyVersion: String = FaceClustering.STRATEGY_VERSION
)

interface FaceEngineFactory {
    val engineId: String
    val displayName: String
    val modelVersion: String
    val clusteringStrategy: FaceClusteringStrategyInfo
        get() = FaceClusteringStrategyInfo(FaceClustering.STRATEGY_VERSION)
    fun isInstalled(context: Context): Boolean
    fun create(context: Context): FaceEngine
    fun create(context: Context, @Suppress("UNUSED_PARAMETER") detectionThreshold: Float): FaceEngine = create(context)
    suspend fun downloadModel(
        context: Context,
        force: Boolean = false,
        onStage: (String) -> Unit = {},
        onDetailedProgress: (DetailedDownloadProgress) -> Unit = {}
    ): Result<Unit>
}

object FaceEngineRegistry {
    private val factories = LinkedHashMap<String, FaceEngineFactory>()

    @Volatile
    var activeId: String = YoloFaceConstants.ENGINE_ID

    fun register(factory: FaceEngineFactory) {
        factories[factory.engineId] = factory
    }

    fun getFactory(engineId: String = activeId): FaceEngineFactory {
        return factories[engineId]
            ?: if (engineId == BuffaloLFaceEngine.ENGINE_ID) BuffaloLFaceEngineFactory else YoloFaceEngineFactory
    }

}

object YoloFaceEngineFactory : FaceEngineFactory {
    override val engineId: String = YoloFaceConstants.ENGINE_ID
    override val displayName: String = YoloFaceConstants.DISPLAY_NAME
    override val modelVersion: String = YoloFaceConstants.MODEL_VERSION

    override fun isInstalled(context: Context): Boolean = YoloFaceModelManager.isInstalled(context)

    override fun create(context: Context): FaceEngine = YoloFacePipeline(context.applicationContext)

    override suspend fun downloadModel(
        context: Context,
        force: Boolean,
        onStage: (String) -> Unit,
        onDetailedProgress: (DetailedDownloadProgress) -> Unit
    ): Result<Unit> = YoloFaceModelManager.downloadModels(context, force, onStage, onDetailedProgress)
}

enum class FaceProcessingOperation {
    INDEXING,
    SCANNING,
    RESCANNING,
    CLUSTERING,
    GROUPING,
    DOWNLOAD,
    MODEL_DOWNLOAD,
    FACE_DB_MUTATION,
    RESET
}

object FaceProcessingCoordinator {
    private val active = java.util.concurrent.atomic.AtomicReference<FaceProcessingOperation?>(null)
    private val _isProcessingActive = kotlinx.coroutines.flow.MutableStateFlow(false)
    val isProcessingActive: kotlinx.coroutines.flow.StateFlow<Boolean> = _isProcessingActive

    class Handle internal constructor(private val op: FaceProcessingOperation) : Closeable {
        override fun close() {
            active.compareAndSet(op, null)
            _isProcessingActive.value = active.get() != null
        }
    }

    fun init(@Suppress("UNUSED_PARAMETER") context: Context) {
        refreshState()
    }

    fun refreshState() {
        _isProcessingActive.value = active.get() != null
    }

    fun isBusy(@Suppress("UNUSED_PARAMETER") context: Context? = null): Boolean = active.get() != null

    fun beginOperation(
        @Suppress("UNUSED_PARAMETER") operationId: String = "",
        type: FaceProcessingOperation = FaceProcessingOperation.INDEXING,
        @Suppress("UNUSED_PARAMETER") engineId: String? = null,
        @Suppress("UNUSED_PARAMETER") description: String = ""
    ): Handle {
        active.set(type)
        _isProcessingActive.value = true
        return Handle(type)
    }

    inline fun <T> runIfIdle(block: () -> T): T? =
        if (isBusy()) null else block()
}

class YoloFacePipeline(context: Context) : FaceEngine {

    private val appContext: Context = context.applicationContext
    override val engineId: String = YoloFaceConstants.ENGINE_ID
    override val displayName: String = YoloFaceConstants.DISPLAY_NAME
    override val modelVersion: String = YoloFaceConstants.MODEL_VERSION

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val detectorSession: OrtSession
    private val embedderSession: OrtSession
    private val detectorInputName: String
    private val embedderInputName: String
    private val embedderIsNchw: Boolean
    @Volatile
    private var embedderSupportsDynamicBatch: Boolean

    // Reusable buffers guarded by inferenceLock to eliminate ~10MB/photo GC churn
    private val inferenceLock = Any()
    private val detSize = YoloFaceConstants.YOLO_INPUT_SIZE
    private val faceSize = YoloFaceConstants.FACE_INPUT_SIZE
    private val letterboxBitmap: Bitmap = Bitmap.createBitmap(detSize, detSize, Bitmap.Config.ARGB_8888)
    private val letterboxCanvas: Canvas = Canvas(letterboxBitmap)
    private val filterPaint: Paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val alignPaint: Paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val letterboxDstRect: RectF = RectF()
    private val detPixels: IntArray = IntArray(detSize * detSize)
    private val detInput: FloatArray = FloatArray(3 * detSize * detSize)
    private val facePixels: IntArray = IntArray(faceSize * faceSize)
    private val singleFaceInput: FloatArray = FloatArray(3 * faceSize * faceSize)
    private val lapGray: FloatArray = FloatArray(faceSize * faceSize)

    init {
        var det: OrtSession? = null
        try {
            OrtSession.SessionOptions().use { detOpts ->
                configureFastSessionOptions(detOpts)
                det = env.createSession(YoloFaceModelManager.getDetectorFile(context).absolutePath, detOpts)
            }
            OrtSession.SessionOptions().use { embOpts ->
                configureFastSessionOptions(embOpts)
                embedderSession = env.createSession(YoloFaceModelManager.getEmbedderFile(context).absolutePath, embOpts)
            }
            detectorSession = requireNotNull(det)
            detectorInputName = detectorSession.inputNames.first()
            embedderInputName = embedderSession.inputNames.first()
            val embedShape = (embedderSession.inputInfo[embedderInputName]?.info as? ai.onnxruntime.TensorInfo)?.shape
            embedderIsNchw = embedShape != null && embedShape.size == 4 && embedShape[1] == 3L
            embedderSupportsDynamicBatch = embedShape != null && embedShape.size == 4 && embedShape[0] <= 0L
        } catch (t: Throwable) {
            runCatching { det?.close() }
            runCatching { if (!letterboxBitmap.isRecycled) letterboxBitmap.recycle() }
            throw t
        }
    }

    override fun detectAndEmbed(bitmap: Bitmap, minScore: Float): List<RawFaceDetection> {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return emptyList()
        synchronized(inferenceLock) {
            val rawBoxes = detectFacesLocked(bitmap, minScore.coerceIn(0.15f, 0.95f))
            if (rawBoxes.isEmpty()) return emptyList()

            val alignedFaces = ArrayList<Bitmap>(rawBoxes.size)
            val keptDetections = ArrayList<RawFaceDetection>(rawBoxes.size)
            val directions = ArrayList<FaceDirection>(rawBoxes.size)
            val blurs = FloatArray(rawBoxes.size)

            try {
                for (det in rawBoxes) {
                    val aligned = alignFace(bitmap, det, alignPaint) ?: continue
                    val direction = estimateFaceDirection(det.landmarks)
                    val blur = computeLaplacianVarianceInternal(aligned, direction, facePixels, lapGray)
                    val idx = keptDetections.size
                    alignedFaces.add(aligned)
                    keptDetections.add(det)
                    directions.add(direction)
                    blurs[idx] = blur
                }
                if (keptDetections.isEmpty()) return emptyList()

                val embeddings = embedAlignedFacesLocked(alignedFaces)
                val out = ArrayList<RawFaceDetection>(keptDetections.size)
                for (i in keptDetections.indices) {
                    val emb = embeddings.getOrNull(i) ?: continue
                    if (emb.isEmpty()) continue
                    out.add(
                        keptDetections[i].copy(
                            embedding = emb,
                            blurValue = blurs[i],
                            isSideways = directions[i] != FaceDirection.STRAIGHT
                        )
                    )
                }
                return out
            } finally {
                for (bmp in alignedFaces) {
                    if (bmp !== bitmap && !bmp.isRecycled) bmp.recycle()
                }
            }
        }
    }

    override fun embedManualCrop(bitmap: Bitmap, box: RectF): FloatArray? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val left = (box.left * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val top = (box.top * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        val right = (box.right * bitmap.width).toInt().coerceIn(left + 1, bitmap.width)
        val bottom = (box.bottom * bitmap.height).toInt().coerceIn(top + 1, bitmap.height)
        val crop = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
        val scaled = Bitmap.createScaledBitmap(crop, faceSize, faceSize, true)
        if (scaled !== crop && crop !== bitmap && !crop.isRecycled) crop.recycle()
        return try {
            synchronized(inferenceLock) { embedAlignedFaceLocked(scaled) }
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    override fun embedFaces(
        imageUri: android.net.Uri,
        detections: List<RawFaceDetection>
    ): List<RawFaceDetection> {
        if (detections.isEmpty()) return emptyList()
        val decoded = FaceImageDecoder.decodeOrientedImage(
            appContext,
            imageUri,
            maxDimension = 1600,
            skipVideoCheck = true,
            requireOriginal = false
        ) ?: return detections
        return try {
            synchronized(inferenceLock) {
                detections.map { det ->
                    val emb = if (det.landmarks.size == 5) {
                        val aligned = alignFace(decoded.bitmap, det, alignPaint)
                        if (aligned != null) {
                            try {
                                embedAlignedFaceLocked(aligned)
                            } finally {
                                if (aligned !== decoded.bitmap && !aligned.isRecycled) aligned.recycle()
                            }
                        } else embedManualCrop(decoded.bitmap, det.box)
                    } else {
                        embedManualCrop(decoded.bitmap, det.box)
                    }
                    if (emb != null && emb.isNotEmpty()) det.copy(embedding = emb) else det
                }
            }
        } finally {
            decoded.bitmap.recycle()
        }
    }

    private fun detectFacesLocked(bitmap: Bitmap, minScore: Float): List<RawFaceDetection> {
        val inputSize = detSize
        val scale = min(inputSize.toFloat() / bitmap.width, inputSize.toFloat() / bitmap.height)
        val newW = max(1, (bitmap.width * scale).toInt())
        val newH = max(1, (bitmap.height * scale).toInt())
        val padX = (inputSize - newW) * 0.5f
        val padY = (inputSize - newH) * 0.5f

        letterboxCanvas.drawColor(LETTERBOX_GRAY)
        letterboxDstRect.set(padX, padY, padX + newW, padY + newH)
        letterboxCanvas.drawBitmap(bitmap, null, letterboxDstRect, filterPaint)

        letterboxBitmap.getPixels(detPixels, 0, inputSize, 0, 0, inputSize, inputSize)

        val plane = inputSize * inputSize
        val plane2 = plane * 2
        val pixels = detPixels
        val inputData = detInput
        val inv255 = INV_255
        for (i in 0 until plane) {
            val px = pixels[i]
            inputData[i] = ((px ushr 16) and 0xFF) * inv255
            inputData[plane + i] = ((px ushr 8) and 0xFF) * inv255
            inputData[plane2 + i] = (px and 0xFF) * inv255
        }

        val shape = longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong())
        val detections = ArrayList<RawFaceDetection>(8)
        val invScaleW = 1f / (scale * bitmap.width)
        val invScaleH = 1f / (scale * bitmap.height)
        val bmpW = bitmap.width.toFloat()
        val bmpH = bitmap.height.toFloat()

        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData), shape).use { tensor ->
            detectorSession.run(mapOf(detectorInputName to tensor)).use { result ->
                val outVal = result[0]
                val fb = (outVal as? OnnxTensor)?.floatBuffer
                if (fb != null) {
                    val total = fb.remaining()
                    val rowLen = 16
                    val rows = total / rowLen
                    for (r in 0 until rows) {
                        val base = r * rowLen
                        val score = fb.get(base + 4) * fb.get(base + 15)
                        if (score < minScore) continue

                        val cx = fb.get(base)
                        val cy = fb.get(base + 1)
                        val w = fb.get(base + 2)
                        val h = fb.get(base + 3)
                        val cl = (((cx - w * 0.5f) - padX) * invScaleW).coerceIn(0f, 1f)
                        val ct = (((cy - h * 0.5f) - padY) * invScaleH).coerceIn(0f, 1f)
                        val cr = (((cx + w * 0.5f) - padX) * invScaleW).coerceIn(0f, 1f)
                        val cb = (((cy + h * 0.5f) - padY) * invScaleH).coerceIn(0f, 1f)
                        if ((cr - cl) * bmpW < YoloFaceConstants.MIN_FACE_SIZE_PX ||
                            (cb - ct) * bmpH < YoloFaceConstants.MIN_FACE_SIZE_PX
                        ) continue

                        val landmarks = List(5) { k ->
                            val lx = ((fb.get(base + 5 + k * 2) - padX) * invScaleW).coerceIn(0f, 1f)
                            val ly = ((fb.get(base + 6 + k * 2) - padY) * invScaleH).coerceIn(0f, 1f)
                            PointF(lx, ly)
                        }
                        detections.add(RawFaceDetection(cl, ct, cr, cb, score, landmarks))
                    }
                } else {
                    val raw = flattenFloatOutput(outVal.value) ?: return emptyList()
                    val rowLen = 16
                    val rows = raw.size / rowLen
                    for (r in 0 until rows) {
                        val base = r * rowLen
                        val score = raw[base + 4] * raw[base + 15]
                        if (score < minScore) continue

                        val cx = raw[base]
                        val cy = raw[base + 1]
                        val w = raw[base + 2]
                        val h = raw[base + 3]
                        val cl = (((cx - w * 0.5f) - padX) * invScaleW).coerceIn(0f, 1f)
                        val ct = (((cy - h * 0.5f) - padY) * invScaleH).coerceIn(0f, 1f)
                        val cr = (((cx + w * 0.5f) - padX) * invScaleW).coerceIn(0f, 1f)
                        val cb = (((cy + h * 0.5f) - padY) * invScaleH).coerceIn(0f, 1f)
                        if ((cr - cl) * bmpW < YoloFaceConstants.MIN_FACE_SIZE_PX ||
                            (cb - ct) * bmpH < YoloFaceConstants.MIN_FACE_SIZE_PX
                        ) continue

                        val landmarks = List(5) { k ->
                            val lx = ((raw[base + 5 + k * 2] - padX) * invScaleW).coerceIn(0f, 1f)
                            val ly = ((raw[base + 6 + k * 2] - padY) * invScaleH).coerceIn(0f, 1f)
                            PointF(lx, ly)
                        }
                        detections.add(RawFaceDetection(cl, ct, cr, cb, score, landmarks))
                    }
                }
            }
        }

        return greedyNms(detections, YoloFaceConstants.IOU_THRESHOLD)
    }

    private fun packFaceIntoBuffer(aligned: Bitmap, dest: FloatArray, offset: Int) {
        val size = faceSize
        val plane = size * size
        aligned.getPixels(facePixels, 0, size, 0, 0, size, size)
        val pixels = facePixels
        val inv128 = INV_128
        if (embedderIsNchw) {
            val plane2 = plane * 2
            for (i in 0 until plane) {
                val px = pixels[i]
                dest[offset + i] = (((px ushr 16) and 0xFF) - 127.5f) * inv128
                dest[offset + plane + i] = (((px ushr 8) and 0xFF) - 127.5f) * inv128
                dest[offset + plane2 + i] = ((px and 0xFF) - 127.5f) * inv128
            }
        } else {
            for (i in 0 until plane) {
                val px = pixels[i]
                val base = offset + i * 3
                dest[base] = (((px ushr 16) and 0xFF) - 127.5f) * inv128
                dest[base + 1] = (((px ushr 8) and 0xFF) - 127.5f) * inv128
                dest[base + 2] = ((px and 0xFF) - 127.5f) * inv128
            }
        }
    }

    private fun embedAlignedFacesLocked(alignedFaces: List<Bitmap>): List<FloatArray?> {
        val n = alignedFaces.size
        if (n == 0) return emptyList()
        if (n == 1 || !embedderSupportsDynamicBatch) {
            return alignedFaces.map { embedAlignedFaceLocked(it) }
        }

        // Batch all faces in a group photo into a single ONNX session.run() call
        val stride = 3 * faceSize * faceSize
        val batchInput = FloatArray(n * stride)
        for (i in 0 until n) {
            packFaceIntoBuffer(alignedFaces[i], batchInput, i * stride)
        }
        val shape = if (embedderIsNchw) {
            longArrayOf(n.toLong(), 3, faceSize.toLong(), faceSize.toLong())
        } else {
            longArrayOf(n.toLong(), faceSize.toLong(), faceSize.toLong(), 3)
        }

        val batched = runCatching {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(batchInput), shape).use { tensor ->
                embedderSession.run(mapOf(embedderInputName to tensor)).use { result ->
                    val raw = extractFloatArray(result[0]) ?: return@runCatching null
                    if (raw.size < n || raw.size % n != 0) return@runCatching null
                    val dim = raw.size / n
                    List(n) { idx ->
                        val vec = raw.copyOfRange(idx * dim, (idx + 1) * dim)
                        l2NormalizeInPlace(vec)
                    }
                }
            }
        }.getOrNull()

        if (batched != null) return batched
        embedderSupportsDynamicBatch = false
        return alignedFaces.map { embedAlignedFaceLocked(it) }
    }

    private fun embedAlignedFaceLocked(aligned: Bitmap): FloatArray? {
        packFaceIntoBuffer(aligned, singleFaceInput, 0)
        val shape = if (embedderIsNchw) {
            longArrayOf(1, 3, faceSize.toLong(), faceSize.toLong())
        } else {
            longArrayOf(1, faceSize.toLong(), faceSize.toLong(), 3)
        }

        return OnnxTensor.createTensor(env, FloatBuffer.wrap(singleFaceInput), shape).use { tensor ->
            embedderSession.run(mapOf(embedderInputName to tensor)).use { result ->
                val vec = extractFloatArray(result[0]) ?: return null
                l2NormalizeInPlace(vec)
            }
        }
    }

    override fun close() {
        synchronized(inferenceLock) {
            runCatching { detectorSession.close() }
            runCatching { embedderSession.close() }
            runCatching { if (!letterboxBitmap.isRecycled) letterboxBitmap.recycle() }
        }
    }

    companion object {
        private const val INV_255 = 1f / 255f
        private const val INV_128 = 1f / 128.0f
        private const val LETTERBOX_GRAY = -0x8d8d8e // Color.rgb(114, 114, 114) = 0xFF727272

        internal fun configureFastSessionOptions(opts: OrtSession.SessionOptions) {
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
            val threads = max(2, min(4, cores / 2))
            opts.setInterOpNumThreads(1)
            opts.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.EXTENDED_OPT)
            runCatching { opts.setMemoryPatternOptimization(true) }
            runCatching { opts.setCPUArenaAllocator(true) }
            runCatching { opts.addConfigEntry("session.intra_op.allow_spinning", "0") }
            runCatching { opts.addConfigEntry("session.set_denormal_as_zero", "1") }
            // XNNPACK delivers 2x-3x faster Conv2D/DepthwiseConv on ARM64 Android CPUs.
            // Per ONNX Runtime docs, set ORT's own intra-op threads to 1 when XNNPACK is active
            // to avoid thread-pool contention between ORT and XNNPACK's internal pthreadpool.
            val xnnpackEnabled = runCatching {
                opts.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
                true
            }.getOrDefault(false)
            opts.setIntraOpNumThreads(if (xnnpackEnabled) 1 else threads)
        }

        /**
         * Memory-safe ONNX Runtime session options for large FP32 models (e.g. Buffalo-L's 166 MB
         * ResNet-50 `w600k_r50.onnx`). Disables XNNPACK weight pre-packing (~170+ MB duplicate
         * native RAM) and disables the persistent CPU arena so activation buffers are freed
         * immediately after each face instead of triggering Android LMKD / native OOM crashes.
         */
        internal fun configureLowRamSessionOptions(opts: OrtSession.SessionOptions) {
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
            val threads = max(2, min(4, cores / 2))
            opts.setIntraOpNumThreads(threads)
            opts.setInterOpNumThreads(1)
            opts.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            runCatching { opts.setMemoryPatternOptimization(false) }
            runCatching { opts.setCPUArenaAllocator(false) }
            runCatching { opts.addConfigEntry("session.intra_op.allow_spinning", "0") }
            runCatching { opts.addConfigEntry("session.set_denormal_as_zero", "1") }
        }

        internal fun extractFloatArray(value: ai.onnxruntime.OnnxValue?): FloatArray? {
            val tensor = value as? OnnxTensor
            if (tensor != null) {
                val fb = tensor.floatBuffer
                if (fb != null) {
                    val out = FloatArray(fb.remaining())
                    fb.duplicate().get(out)
                    return out
                }
            }
            return flattenFloatOutput(value?.value)
        }

        internal fun l2NormalizeInPlace(vec: FloatArray): FloatArray {
            var normSq = 0.0
            for (v in vec) normSq += v * v
            val norm = sqrt(normSq).toFloat()
            if (norm <= 1e-12f) return vec
            val invNorm = 1f / norm
            for (i in vec.indices) vec[i] *= invNorm
            return vec
        }

        fun alignFace(
            source: Bitmap,
            detection: RawFaceDetection,
            paint: Paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        ): Bitmap? {
            val size = YoloFaceConstants.FACE_INPUT_SIZE
            if (detection.landmarks.size != 5) {
                val l = (detection.left * source.width).toInt().coerceIn(0, source.width - 1)
                val t = (detection.top * source.height).toInt().coerceIn(0, source.height - 1)
                val r = (detection.right * source.width).toInt().coerceIn(l + 1, source.width)
                val b = (detection.bottom * source.height).toInt().coerceIn(t + 1, source.height)
                val crop = Bitmap.createBitmap(source, l, t, r - l, b - t)
                val scaled = Bitmap.createScaledBitmap(crop, size, size, true)
                if (scaled !== crop && crop !== source && !crop.isRecycled) crop.recycle()
                return scaled
            }

            val src = Array(5) { i ->
                PointF(detection.landmarks[i].x * source.width, detection.landmarks[i].y * source.height)
            }
            val matrix = estimateSimilarityMatrix(src, YoloFaceConstants.IDEAL_5_LANDMARKS) ?: return null
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(source, matrix, paint)
            return out
        }

        fun estimateSimilarityMatrix(src: Array<PointF>, dst: Array<PointF>): Matrix? {
            if (src.size != dst.size || src.size < 2) return null
            val n = src.size.toDouble()
            var sx = 0.0; var sy = 0.0; var dx = 0.0; var dy = 0.0
            for (i in src.indices) {
                sx += src[i].x; sy += src[i].y
                dx += dst[i].x; dy += dst[i].y
            }
            sx /= n; sy /= n; dx /= n; dy /= n

            var srcVar = 0.0
            var a = 0.0
            var b = 0.0
            for (i in src.indices) {
                val xs = src[i].x - sx
                val ys = src[i].y - sy
                val xd = dst[i].x - dx
                val yd = dst[i].y - dy
                srcVar += xs * xs + ys * ys
                a += xs * xd + ys * yd
                b += xs * yd - ys * xd
            }
            if (srcVar < 1e-6) return null
            val sCos = (a / srcVar).toFloat()
            val sSin = (b / srcVar).toFloat()
            val tx = (dx - (sCos * sx - sSin * sy)).toFloat()
            val ty = (dy - (sSin * sx + sCos * sy)).toFloat()

            return Matrix().apply {
                setValues(floatArrayOf(sCos, -sSin, tx, sSin, sCos, ty, 0f, 0f, 1f))
            }
        }

        fun estimateFaceDirection(landmarks: List<PointF>): FaceDirection {
            if (landmarks.size < 3) return FaceDirection.STRAIGHT
            val leftEyeX = landmarks[0].x
            val rightEyeX = landmarks[1].x
            val noseX = landmarks[2].x
            val eyeSpan = abs(rightEyeX - leftEyeX)
            if (eyeSpan < 1e-5f) return FaceDirection.STRAIGHT
            val minEye = min(leftEyeX, rightEyeX)
            val maxEye = max(leftEyeX, rightEyeX)
            return when {
                noseX < minEye + eyeSpan * 0.15f -> FaceDirection.LEFT
                noseX > maxEye - eyeSpan * 0.15f -> FaceDirection.RIGHT
                else -> FaceDirection.STRAIGHT
            }
        }

        internal fun computeLaplacianVarianceInternal(
            aligned112: Bitmap,
            direction: FaceDirection,
            pixelsBuf: IntArray,
            grayBuf: FloatArray
        ): Float {
            val w = aligned112.width
            val h = aligned112.height
            if (w < 4 || h < 4) return 0f
            val xStart = if (direction == FaceDirection.LEFT) min(YoloFaceConstants.REMOVE_SIDE_COLUMNS, w - 3) else 0
            val xEnd = if (direction == FaceDirection.RIGHT) max(3, w - YoloFaceConstants.REMOVE_SIDE_COLUMNS) else w
            val cw = xEnd - xStart
            if (cw < 3) return 0f

            val pixels = if (pixelsBuf.size >= w * h) pixelsBuf else IntArray(w * h)
            aligned112.getPixels(pixels, 0, w, 0, 0, w, h)
            val gray = if (grayBuf.size >= cw * h) grayBuf else FloatArray(cw * h)
            for (y in 0 until h) {
                val rowOff = y * w
                val outOff = y * cw
                for (x in 0 until cw) {
                    val px = pixels[rowOff + xStart + x]
                    gray[outOff + x] = 0.299f * ((px ushr 16) and 0xFF) +
                        0.587f * ((px ushr 8) and 0xFF) +
                        0.114f * (px and 0xFF)
                }
            }

            var sum = 0.0
            var sumSq = 0.0
            var count = 0
            for (y in 1 until h - 1) {
                for (x in 1 until cw - 1) {
                    val idx = y * cw + x
                    val lap = (gray[idx - cw] + gray[idx + cw] + gray[idx - 1] + gray[idx + 1] - 4f * gray[idx]).toDouble()
                    sum += lap
                    sumSq += lap * lap
                    count++
                }
            }
            if (count == 0) return 0f
            val mean = sum / count
            return max(0.0, (sumSq / count) - mean * mean).toFloat()
        }

        fun greedyNms(detections: List<RawFaceDetection>, iouThreshold: Float): List<RawFaceDetection> {
            val sorted = detections.sortedByDescending { it.score }
            val kept = ArrayList<RawFaceDetection>(sorted.size)
            for (cand in sorted) {
                if (kept.none { iou(it, cand) > iouThreshold }) {
                    kept.add(cand)
                }
            }
            return kept
        }

        fun iou(a: RawFaceDetection, b: RawFaceDetection): Float {
            val ix1 = max(a.left, b.left)
            val iy1 = max(a.top, b.top)
            val ix2 = min(a.right, b.right)
            val iy2 = min(a.bottom, b.bottom)
            val inter = max(0f, ix2 - ix1) * max(0f, iy2 - iy1)
            if (inter <= 0f) return 0f
            val areaA = max(0f, a.right - a.left) * max(0f, a.bottom - a.top)
            val areaB = max(0f, b.right - b.left) * max(0f, b.bottom - b.top)
            val union = areaA + areaB - inter
            return if (union > 0f) inter / union else 0f
        }

        fun computeContinuousQuality(
            score: Float,
            blurValue: Float,
            isSideways: Boolean,
            boxWidthNorm: Float = 0.20f,
            boxHeightNorm: Float = 0.25f
        ): Float {
            val safeConf = if (score.isFinite()) score.coerceIn(0f, 1f) else 0.5f
            val blurScore = if (blurValue.isFinite()) (blurValue / 400.0f).coerceIn(0.05f, 1.0f) else 0.5f
            val poseScore = if (isSideways) 0.45f else 0.90f
            val sizeRatio = (boxWidthNorm.coerceAtLeast(0f) * boxHeightNorm.coerceAtLeast(0f)).coerceIn(0.0001f, 1.0f)
            return (safeConf * 0.35f + blurScore * 0.35f + poseScore * 0.20f + min(sizeRatio * 10f, 0.10f))
                .coerceIn(0.05f, 1.0f)
        }

        fun l2Normalize(vec: FloatArray): FloatArray {
            var normSq = 0.0
            for (v in vec) normSq += v * v
            val norm = sqrt(normSq).toFloat()
            if (norm <= 1e-12f) return vec
            return FloatArray(vec.size) { vec[it] / norm }
        }

        internal fun flattenFloatOutput(value: Any?): FloatArray? = when (value) {
            is FloatArray -> value
            is Array<*> -> {
                fun countSize(node: Any?): Int = when (node) {
                    is FloatArray -> node.size
                    is Array<*> -> {
                        var sum = 0
                        for (child in node) sum += countSize(child)
                        sum
                    }
                    else -> 0
                }
                val total = countSize(value)
                val out = FloatArray(total)
                var pos = 0
                fun copyInto(node: Any?) {
                    when (node) {
                        is FloatArray -> {
                            System.arraycopy(node, 0, out, pos, node.size)
                            pos += node.size
                        }
                        is Array<*> -> for (child in node) copyInto(child)
                    }
                }
                copyInto(value)
                out
            }
            else -> null
        }
    }
}
