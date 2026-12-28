package com.amresalehin.emregallery.people.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Lean on-device Buffalo-L engine (SCRFD `det_10g.onnx` + ArcFace `w600k_r50.onnx`),
 * reusing shared alignment, blur, NMS, and L2-normalization from [YoloFacePipeline].
 */
class BuffaloLFaceEngine(context: Context) : FaceEngine {

    private val appContext: Context = context.applicationContext
    override val engineId: String = ENGINE_ID
    override val displayName: String = DISPLAY_NAME
    override val modelVersion: String = MODEL_VERSION

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val detectorSession: OrtSession
    private val recognitionSession: OrtSession
    private val detectorInputName: String
    private val recognitionInputName: String
    private val detectorOutputLastDims: List<Pair<String, Int>>
    @Volatile
    private var recognitionSupportsDynamicBatch: Boolean

    // Reusable buffers guarded by inferenceLock to eliminate ~10MB/photo GC churn
    private val inferenceLock = Any()
    private val detCanvasBmp: Bitmap = Bitmap.createBitmap(DETECT_SIZE, DETECT_SIZE, Bitmap.Config.ARGB_8888)
    private val detCanvas: Canvas = Canvas(detCanvasBmp)
    private val filterPaint: Paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val alignPaint: Paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val detDstRect: RectF = RectF()
    private val detPixels: IntArray = IntArray(DETECT_SIZE * DETECT_SIZE)
    private val detInput: FloatArray = FloatArray(3 * DETECT_SIZE * DETECT_SIZE)
    private val facePixels: IntArray = IntArray(RECOGNITION_SIZE * RECOGNITION_SIZE)
    private val singleFaceInput: FloatArray = FloatArray(3 * RECOGNITION_SIZE * RECOGNITION_SIZE)
    private val lapGray: FloatArray = FloatArray(RECOGNITION_SIZE * RECOGNITION_SIZE)

    init {
        val dir = getModelDir(context)
        var det: OrtSession? = null
        try {
            OrtSession.SessionOptions().use { opts ->
                YoloFacePipeline.configureFastSessionOptions(opts)
                det = env.createSession(File(dir, DETECTOR_FILE).absolutePath, opts)
                recognitionSession = env.createSession(File(dir, RECOGNITION_FILE).absolutePath, opts)
            }
            detectorSession = requireNotNull(det)
            detectorInputName = detectorSession.inputNames.first()
            recognitionInputName = recognitionSession.inputNames.first()
            detectorOutputLastDims = detectorSession.outputNames.map { name ->
                val infoShape = (detectorSession.outputInfo[name]?.info as? ai.onnxruntime.TensorInfo)?.shape
                name to (infoShape?.lastOrNull()?.toInt() ?: 1)
            }
            val recShape = (recognitionSession.inputInfo[recognitionInputName]?.info as? ai.onnxruntime.TensorInfo)?.shape
            recognitionSupportsDynamicBatch = recShape != null && recShape.size == 4 && recShape[0] <= 0L
        } catch (t: Throwable) {
            runCatching { det?.close() }
            runCatching { if (!detCanvasBmp.isRecycled) detCanvasBmp.recycle() }
            throw t
        }
    }

    override fun detectAndEmbed(bitmap: Bitmap, minScore: Float): List<RawFaceDetection> {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return emptyList()
        synchronized(inferenceLock) {
            val detections = detectFacesLocked(bitmap, minScore.coerceIn(0.15f, 0.95f))
            if (detections.isEmpty()) return emptyList()

            val alignedFaces = ArrayList<Bitmap>(detections.size)
            val keptDetections = ArrayList<RawFaceDetection>(detections.size)
            val directions = ArrayList<FaceDirection>(detections.size)
            val blurs = FloatArray(detections.size)

            try {
                for (det in detections) {
                    val aligned = YoloFacePipeline.alignFace(bitmap, det, alignPaint) ?: continue
                    val direction = YoloFacePipeline.estimateFaceDirection(det.landmarks)
                    val blur = YoloFacePipeline.computeLaplacianVarianceInternal(aligned, direction, facePixels, lapGray)
                    val idx = keptDetections.size
                    alignedFaces.add(aligned)
                    keptDetections.add(det)
                    directions.add(direction)
                    blurs[idx] = blur
                }
                if (keptDetections.isEmpty()) return emptyList()

                val embeddings = inferEmbeddingsBatchLocked(alignedFaces)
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
        val scaled = Bitmap.createScaledBitmap(crop, RECOGNITION_SIZE, RECOGNITION_SIZE, true)
        if (scaled !== crop && crop !== bitmap && !crop.isRecycled) crop.recycle()
        return try {
            synchronized(inferenceLock) { inferEmbeddingLocked(scaled) }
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
                        val aligned = YoloFacePipeline.alignFace(decoded.bitmap, det, alignPaint)
                        if (aligned != null) {
                            try {
                                inferEmbeddingLocked(aligned)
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

    private data class Output(val values: FloatArray, val dims: Int)

    private fun detectFacesLocked(bitmap: Bitmap, minScore: Float): List<RawFaceDetection> {
        val scale = min(DETECT_SIZE.toFloat() / bitmap.width, DETECT_SIZE.toFloat() / bitmap.height)
        val newW = max(1, (bitmap.width * scale).toInt())
        val newH = max(1, (bitmap.height * scale).toInt())

        detCanvas.drawColor(Color.BLACK)
        detDstRect.set(0f, 0f, newW.toFloat(), newH.toFloat())
        detCanvas.drawBitmap(bitmap, null, detDstRect, filterPaint)

        packChwIntoBuffer(detCanvasBmp, DETECT_SIZE, detPixels, detInput, offset = 0, mean = 127.5f, invStd = INV_128)

        val shape = longArrayOf(1, 3, DETECT_SIZE.toLong(), DETECT_SIZE.toLong())
        val outputs = ArrayList<Output>(detectorOutputLastDims.size)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(detInput), shape).use { tensor ->
            detectorSession.run(mapOf(detectorInputName to tensor)).use { result ->
                for ((name, lastDim) in detectorOutputLastDims) {
                    val flat = YoloFacePipeline.extractFloatArray(result.get(name).orElse(null)) ?: continue
                    outputs.add(Output(flat, lastDim))
                }
            }
        }

        val candidates = ArrayList<RawFaceDetection>(8)
        val invScaleW = 1f / (scale * bitmap.width)
        val invScaleH = 1f / (scale * bitmap.height)
        val bmpW = bitmap.width.toFloat()
        val bmpH = bitmap.height.toFloat()

        for (stride in STRIDES) {
            val grid = DETECT_SIZE / stride
            val cells = grid * grid
            val scoreOut = outputs.firstOrNull { it.dims == 1 && (it.values.size == cells * 2 || it.values.size == cells) } ?: continue
            val anchors = scoreOut.values.size / cells
            val boxOut = outputs.firstOrNull { it.dims == 4 && it.values.size == scoreOut.values.size * 4 } ?: continue
            val kpOut = outputs.firstOrNull { it.dims == 10 && it.values.size == scoreOut.values.size * 10 }

            val scores = scoreOut.values
            val boxes = boxOut.values
            val kps = kpOut?.values
            val strideF = stride.toFloat()
            for (i in scores.indices) {
                val score = scores[i]
                if (!score.isFinite() || score < minScore) continue
                val cell = i / anchors
                val cx = (cell % grid) * strideF
                val cy = (cell / grid) * strideF
                val bo = i * 4
                val l = ((cx - boxes[bo] * strideF) * invScaleW).coerceIn(0f, 1f)
                val t = ((cy - boxes[bo + 1] * strideF) * invScaleH).coerceIn(0f, 1f)
                val r = ((cx + boxes[bo + 2] * strideF) * invScaleW).coerceIn(0f, 1f)
                val b = ((cy + boxes[bo + 3] * strideF) * invScaleH).coerceIn(0f, 1f)
                if ((r - l) * bmpW < MIN_FACE_SIZE_PX || (b - t) * bmpH < MIN_FACE_SIZE_PX) continue

                val landmarks = if (kps != null && i * 10 + 9 < kps.size) {
                    val ko = i * 10
                    List(5) { k ->
                        PointF(
                            ((cx + kps[ko + k * 2] * strideF) * invScaleW).coerceIn(0f, 1f),
                            ((cy + kps[ko + k * 2 + 1] * strideF) * invScaleH).coerceIn(0f, 1f)
                        )
                    }
                } else emptyList()

                candidates.add(RawFaceDetection(l, t, r, b, score, landmarks))
            }
        }
        return YoloFacePipeline.greedyNms(candidates, NMS_THRESHOLD)
    }

    private fun inferEmbeddingsBatchLocked(alignedFaces: List<Bitmap>): List<FloatArray?> {
        val n = alignedFaces.size
        if (n == 0) return emptyList()
        if (n == 1 || !recognitionSupportsDynamicBatch) {
            return alignedFaces.map { inferEmbeddingLocked(it) }
        }

        val stride = 3 * RECOGNITION_SIZE * RECOGNITION_SIZE
        val batchInput = FloatArray(n * stride)
        for (i in 0 until n) {
            packChwIntoBuffer(
                alignedFaces[i],
                RECOGNITION_SIZE,
                facePixels,
                batchInput,
                offset = i * stride,
                mean = 127.5f,
                invStd = INV_127_5
            )
        }
        val shape = longArrayOf(n.toLong(), 3, RECOGNITION_SIZE.toLong(), RECOGNITION_SIZE.toLong())
        val batched = runCatching {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(batchInput), shape).use { tensor ->
                recognitionSession.run(mapOf(recognitionInputName to tensor)).use { result ->
                    val raw = YoloFacePipeline.extractFloatArray(result[0]) ?: return@runCatching null
                    if (raw.size != n * EMBEDDING_DIMENSION) return@runCatching null
                    List(n) { idx ->
                        val vec = raw.copyOfRange(idx * EMBEDDING_DIMENSION, (idx + 1) * EMBEDDING_DIMENSION)
                        if (vec.any { !it.isFinite() }) null else YoloFacePipeline.l2NormalizeInPlace(vec)
                    }
                }
            }
        }.getOrNull()

        if (batched != null) return batched
        recognitionSupportsDynamicBatch = false
        return alignedFaces.map { inferEmbeddingLocked(it) }
    }

    private fun inferEmbeddingLocked(face112: Bitmap): FloatArray? {
        packChwIntoBuffer(face112, RECOGNITION_SIZE, facePixels, singleFaceInput, offset = 0, mean = 127.5f, invStd = INV_127_5)
        val shape = longArrayOf(1, 3, RECOGNITION_SIZE.toLong(), RECOGNITION_SIZE.toLong())
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(singleFaceInput), shape).use { tensor ->
            recognitionSession.run(mapOf(recognitionInputName to tensor)).use { result ->
                val vec = YoloFacePipeline.extractFloatArray(result[0]) ?: return null
                if (vec.size != EMBEDDING_DIMENSION || vec.any { !it.isFinite() }) return null
                YoloFacePipeline.l2NormalizeInPlace(vec)
            }
        }
    }

    private fun packChwIntoBuffer(
        bitmap: Bitmap,
        size: Int,
        pixels: IntArray,
        out: FloatArray,
        offset: Int,
        mean: Float,
        invStd: Float
    ) {
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        val plane = size * size
        val plane2 = plane * 2
        for (i in 0 until plane) {
            val px = pixels[i]
            out[offset + i] = (((px ushr 16) and 0xFF) - mean) * invStd
            out[offset + plane + i] = (((px ushr 8) and 0xFF) - mean) * invStd
            out[offset + plane2 + i] = ((px and 0xFF) - mean) * invStd
        }
    }

    override fun close() {
        synchronized(inferenceLock) {
            runCatching { detectorSession.close() }
            runCatching { recognitionSession.close() }
            runCatching { if (!detCanvasBmp.isRecycled) detCanvasBmp.recycle() }
        }
    }

    companion object {
        const val ENGINE_ID = "buffalo_l"
        const val DISPLAY_NAME = "Buffalo L"
        const val MODEL_VERSION = "w600k_r50"
        const val EMBEDDING_DIMENSION = 512
        const val DEFAULT_DETECTION_CONFIDENCE = 0.70f
        const val DEFAULT_RECOGNITION_DISTANCE = 0.60f

        private const val MIN_FACE_SIZE_PX = 24f
        private const val INV_128 = 1f / 128f
        private const val INV_127_5 = 1f / 127.5f
        private const val DETECT_SIZE = 640
        private const val RECOGNITION_SIZE = 112
        private const val NMS_THRESHOLD = 0.4f
        private val STRIDES = intArrayOf(8, 16, 32)
        private const val DETECTOR_FILE = "det_10g.onnx"
        private const val RECOGNITION_FILE = "w600k_r50.onnx"
        private const val MODEL_URL =
            "https://github.com/deepinsight/insightface/releases/download/v0.7/buffalo_l.zip"
        private val REQUIRED_MODELS = setOf(DETECTOR_FILE, RECOGNITION_FILE)

        fun getModelDir(context: Context): File = File(context.filesDir, "face-models/buffalo_l")

        fun isModelInstalled(context: Context): Boolean {
            val dir = getModelDir(context)
            return REQUIRED_MODELS.all { name ->
                dir.resolve(name).let { it.isFile && it.length() > 1024 * 1024 }
            }
        }

        fun deleteModels(context: Context) {
            getModelDir(context).deleteRecursively()
        }

        suspend fun downloadModel(
            context: Context,
            force: Boolean = false,
            onStage: (String) -> Unit = {},
            onDetailedProgress: (DetailedDownloadProgress) -> Unit = {}
        ): Result<Unit> = runCatching {
            val dir = getModelDir(context).apply { mkdirs() }
            if (!force && isModelInstalled(context)) {
                onStage("ready")
                return@runCatching
            }

            onStage("downloading")
            val zipFile = File(dir, "buffalo_l.zip.tmp")
            val startMs = System.currentTimeMillis()
            try {
                val conn = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 25_000
                    readTimeout = 60_000
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) error("HTTP $code downloading Buffalo-L")
                    val total = conn.contentLengthLong.coerceAtLeast(280_000_000L)
                    BufferedInputStream(conn.inputStream).use { input ->
                        zipFile.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var received = 0L
                            var lastEmit = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                                received += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 150L) {
                                    lastEmit = now
                                    val elapsed = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                                    val speed = (received / elapsed).toLong()
                                    val eta = if (speed > 0) ((total - received).coerceAtLeast(0L) / speed) else 0L
                                    onDetailedProgress(DetailedDownloadProgress(received, total, speed, eta, "downloading"))
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }

                onStage("extracting")
                ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        val baseName = File(entry.name).name
                        if (!entry.isDirectory && baseName in REQUIRED_MODELS) {
                            val tmpOut = File(dir, "$baseName.tmp")
                            tmpOut.outputStream().use { out -> zis.copyTo(out) }
                            val dest = File(dir, baseName)
                            if (dest.exists()) dest.delete()
                            if (!tmpOut.renameTo(dest)) {
                                tmpOut.copyTo(dest, overwrite = true)
                                tmpOut.delete()
                            }
                        }
                        zis.closeEntry()
                    }
                }

                check(isModelInstalled(context)) { "Buffalo-L archive did not contain required ONNX models" }
                onStage("ready")
            } catch (e: CancellationException) {
                throw e
            } finally {
                zipFile.delete()
            }
        }
    }
}

object BuffaloLFaceEngineFactory : FaceEngineFactory {
    override val engineId: String = BuffaloLFaceEngine.ENGINE_ID
    override val displayName: String = BuffaloLFaceEngine.DISPLAY_NAME
    override val modelVersion: String = BuffaloLFaceEngine.MODEL_VERSION

    override fun isInstalled(context: Context): Boolean = BuffaloLFaceEngine.isModelInstalled(context)

    override fun create(context: Context): FaceEngine = BuffaloLFaceEngine(context.applicationContext)

    override suspend fun downloadModel(
        context: Context,
        force: Boolean,
        onStage: (String) -> Unit,
        onDetailedProgress: (DetailedDownloadProgress) -> Unit
    ): Result<Unit> = BuffaloLFaceEngine.downloadModel(context, force, onStage, onDetailedProgress)
}
