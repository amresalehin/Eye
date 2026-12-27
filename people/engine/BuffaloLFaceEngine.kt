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

    init {
        val dir = getModelDir(context)
        var det: OrtSession? = null
        try {
            OrtSession.SessionOptions().use { opts ->
                opts.setIntraOpNumThreads(max(1, min(4, Runtime.getRuntime().availableProcessors() / 2)))
                opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                det = env.createSession(File(dir, DETECTOR_FILE).absolutePath, opts)
                recognitionSession = env.createSession(File(dir, RECOGNITION_FILE).absolutePath, opts)
            }
            detectorSession = requireNotNull(det)
        } catch (t: Throwable) {
            runCatching { det?.close() }
            throw t
        }
    }

    override fun detectAndEmbed(bitmap: Bitmap, minScore: Float): List<RawFaceDetection> {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return emptyList()
        val detections = detectFaces(bitmap, minScore.coerceIn(0.15f, 0.95f))
        if (detections.isEmpty()) return emptyList()
        return detections.mapNotNull { det ->
            val aligned = YoloFacePipeline.alignFace(bitmap, det) ?: return@mapNotNull null
            try {
                val direction = YoloFacePipeline.estimateFaceDirection(det.landmarks)
                val blur = YoloFacePipeline.computeLaplacianVariance(aligned, direction)
                val embedding = inferEmbedding(aligned) ?: return@mapNotNull null
                det.copy(
                    embedding = embedding,
                    blurValue = blur,
                    isSideways = direction != FaceDirection.STRAIGHT
                )
            } finally {
                if (aligned !== bitmap && !aligned.isRecycled) aligned.recycle()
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
            inferEmbedding(scaled)
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    override fun embedFaces(
        imageUri: android.net.Uri,
        detections: List<RawFaceDetection>
    ): List<RawFaceDetection> {
        if (detections.isEmpty()) return emptyList()
        val decoded = FaceImageDecoder.decodeOrientedImage(appContext, imageUri, maxDimension = 1600)
            ?: return detections
        return try {
            detections.map { det ->
                val emb = if (det.landmarks.size == 5) {
                    val aligned = YoloFacePipeline.alignFace(decoded.bitmap, det)
                    if (aligned != null) {
                        try {
                            inferEmbedding(aligned)
                        } finally {
                            if (aligned !== decoded.bitmap && !aligned.isRecycled) aligned.recycle()
                        }
                    } else embedManualCrop(decoded.bitmap, det.box)
                } else {
                    embedManualCrop(decoded.bitmap, det.box)
                }
                if (emb != null && emb.isNotEmpty()) det.copy(embedding = emb) else det
            }
        } finally {
            decoded.bitmap.recycle()
        }
    }

    private data class Output(val values: FloatArray, val dims: Int)

    private fun detectFaces(bitmap: Bitmap, minScore: Float): List<RawFaceDetection> {
        val scale = min(DETECT_SIZE.toFloat() / bitmap.width, DETECT_SIZE.toFloat() / bitmap.height)
        val newW = max(1, (bitmap.width * scale).toInt())
        val newH = max(1, (bitmap.height * scale).toInt())

        val canvasBmp = Bitmap.createBitmap(DETECT_SIZE, DETECT_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBmp)
        canvas.drawColor(Color.BLACK)
        val resized = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
        canvas.drawBitmap(resized, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        if (resized !== bitmap && !resized.isRecycled) resized.recycle()

        val input = chwTensor(canvasBmp, DETECT_SIZE, mean = 127.5f, std = 128f)
        canvasBmp.recycle()

        val shape = longArrayOf(1, 3, DETECT_SIZE.toLong(), DETECT_SIZE.toLong())
        val outputs = ArrayList<Output>()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            detectorSession.run(mapOf(detectorSession.inputNames.first() to tensor)).use { result ->
                for (name in detectorSession.outputNames) {
                    val value = result.get(name).orElse(null)?.value ?: continue
                    val flat = YoloFacePipeline.flattenFloatOutput(value) ?: continue
                    val infoShape = (detectorSession.outputInfo[name]?.info as? ai.onnxruntime.TensorInfo)?.shape
                    val lastDim = infoShape?.lastOrNull()?.toInt() ?: 1
                    outputs.add(Output(flat, lastDim))
                }
            }
        }

        val candidates = ArrayList<RawFaceDetection>()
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
            for (i in scores.indices) {
                val score = scores[i]
                if (!score.isFinite() || score < minScore) continue
                val cell = i / anchors
                val cx = (cell % grid) * stride.toFloat()
                val cy = (cell / grid) * stride.toFloat()
                val bo = i * 4
                val l = ((cx - boxes[bo] * stride) / scale / bitmap.width).coerceIn(0f, 1f)
                val t = ((cy - boxes[bo + 1] * stride) / scale / bitmap.height).coerceIn(0f, 1f)
                val r = ((cx + boxes[bo + 2] * stride) / scale / bitmap.width).coerceIn(0f, 1f)
                val b = ((cy + boxes[bo + 3] * stride) / scale / bitmap.height).coerceIn(0f, 1f)
                val faceWpx = (r - l) * bitmap.width
                val faceHpx = (b - t) * bitmap.height
                if (faceWpx < MIN_FACE_SIZE_PX || faceHpx < MIN_FACE_SIZE_PX) continue

                val landmarks = if (kps != null && i * 10 + 9 < kps.size) {
                    val ko = i * 10
                    List(5) { k ->
                        PointF(
                            ((cx + kps[ko + k * 2] * stride) / scale / bitmap.width).coerceIn(0f, 1f),
                            ((cy + kps[ko + k * 2 + 1] * stride) / scale / bitmap.height).coerceIn(0f, 1f)
                        )
                    }
                } else emptyList()

                candidates.add(RawFaceDetection(l, t, r, b, score, landmarks))
            }
        }
        return YoloFacePipeline.greedyNms(candidates, NMS_THRESHOLD)
    }

    private fun inferEmbedding(face112: Bitmap): FloatArray? {
        val input = chwTensor(face112, RECOGNITION_SIZE, mean = 127.5f, std = 127.5f)
        val shape = longArrayOf(1, 3, RECOGNITION_SIZE.toLong(), RECOGNITION_SIZE.toLong())
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            recognitionSession.run(mapOf(recognitionSession.inputNames.first() to tensor)).use { result ->
                val vec = YoloFacePipeline.flattenFloatOutput(result[0].value) ?: return null
                if (vec.size != EMBEDDING_DIMENSION || vec.any { !it.isFinite() }) return null
                YoloFacePipeline.l2Normalize(vec)
            }
        }
    }

    private fun chwTensor(bitmap: Bitmap, size: Int, mean: Float, std: Float): FloatArray {
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        val plane = size * size
        val out = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val px = pixels[i]
            out[i] = (((px ushr 16) and 0xFF) - mean) / std
            out[plane + i] = (((px ushr 8) and 0xFF) - mean) / std
            out[2 * plane + i] = ((px and 0xFF) - mean) / std
        }
        return out
    }

    override fun close() {
        runCatching { detectorSession.close() }
        runCatching { recognitionSession.close() }
    }

    companion object {
        const val ENGINE_ID = "buffalo_l"
        const val DISPLAY_NAME = "Buffalo L"
        const val MODEL_VERSION = "w600k_r50"
        const val EMBEDDING_DIMENSION = 512
        const val DEFAULT_DETECTION_CONFIDENCE = 0.70f
        const val DEFAULT_RECOGNITION_DISTANCE = 0.60f

        private const val MIN_FACE_SIZE_PX = 24f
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
