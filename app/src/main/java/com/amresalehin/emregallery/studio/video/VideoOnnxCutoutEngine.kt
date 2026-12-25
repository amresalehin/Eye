package com.amresalehin.emregallery.studio.video

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * On-device AI subject cutout engine reusing Emre Gallery's existing onnxruntime-android:1.24.2
 * and OkHttpDownloader with zero extra native .so libraries.
 * Downloads the compact U2-Net-P (~4.7 MB) ONNX model on first use into app-private storage.
 */
object VideoOnnxCutoutEngine {
    private const val MODEL_FILENAME = "u2netp.onnx"
    private const val MODEL_URL =
        "https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx"
    private const val INPUT_SIZE = 320

    @Volatile
    private var cachedSession: OrtSession? = null

    fun modelFile(context: Context): File =
        File(File(context.filesDir, "models/video_editor").apply { mkdirs() }, MODEL_FILENAME)

    fun isModelDownloaded(context: Context): Boolean {
        val f = modelFile(context)
        return f.isFile && f.length() > 1_000_000L
    }

    suspend fun ensureModel(
        context: Context,
        onStatus: (String) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        val target = modelFile(context)
        if (target.isFile && target.length() > 1_000_000L) return@withContext target

        onStatus("Downloading AI cutout model (~4.7 MB)…")
        val tmp = File(target.parentFile, "$MODEL_FILENAME.part")
        val req = Request.Builder().url(MODEL_URL).build()
        OkHttpDownloader.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("Could not download AI cutout model (HTTP ${resp.code}).")
            }
            val body = resp.body ?: error("Empty response while downloading AI cutout model.")
            body.byteStream().use { input ->
                FileOutputStream(tmp).use { out -> input.copyTo(out) }
            }
        }
        if (tmp.length() < 1_000_000L) {
            tmp.delete()
            error("Downloaded AI cutout model was incomplete.")
        }
        if (target.exists()) target.delete()
        check(tmp.renameTo(target)) { "Failed to finalize AI cutout model file." }
        target
    }

    /**
     * Runs U2-Net-P subject segmentation on [source] using Emre Gallery's bundled ONNX Runtime
     * and returns an ARGB_8888 bitmap with transparent background.
     */
    suspend fun removeBackground(
        context: Context,
        source: Bitmap,
        onStatus: (String) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.Default) {
        val file = ensureModel(context, onStatus)
        onStatus("Running on-device ONNX cutout…")

        val env = OrtEnvironment.getEnvironment()
        val session = cachedSession ?: synchronized(VideoOnnxCutoutEngine) {
            cachedSession ?: env.createSession(
                file.absolutePath,
                OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
                },
            ).also { cachedSession = it }
        }

        val scaled = Bitmap.createScaledBitmap(source, INPUT_SIZE, INPUT_SIZE, true)
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        if (scaled !== source) scaled.recycle()

        // ImageNet normalization (CHW float32: [1, 3, 320, 320])
        val planeSize = INPUT_SIZE * INPUT_SIZE
        val inputData = FloatArray(3 * planeSize)
        val meanR = 0.485f
        val meanG = 0.456f
        val meanB = 0.406f
        val stdR = 0.229f
        val stdG = 0.224f
        val stdB = 0.225f
        for (i in 0 until planeSize) {
            val px = pixels[i]
            val r = ((px shr 16) and 0xFF) / 255f
            val g = ((px shr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            inputData[i] = (r - meanR) / stdR
            inputData[planeSize + i] = (g - meanG) / stdG
            inputData[2 * planeSize + i] = (b - meanB) / stdB
        }

        val inputName = session.inputNames.first()
        val tensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(inputData),
            longArrayOf(1L, 3L, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()),
        )

        val maskFloats: FloatArray = tensor.use { t ->
            session.run(mapOf(inputName to t)).use { results ->
                val raw = results[0].value
                extractMaskFloats(raw)
            }
        }

        var minVal = Float.POSITIVE_INFINITY
        var maxVal = Float.NEGATIVE_INFINITY
        for (v in maskFloats) {
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }
        val span = (maxVal - minVal).takeIf { it > 1e-6f } ?: 1f

        val maskPixels = IntArray(planeSize)
        for (i in 0 until planeSize) {
            val alpha = (((maskFloats[i] - minVal) / span).coerceIn(0f, 1f) * 255f).toInt()
            maskPixels[i] = Color.argb(alpha, 255, 255, 255)
        }
        val smallMask = Bitmap.createBitmap(maskPixels, INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
        val fullMask = Bitmap.createScaledBitmap(smallMask, source.width, source.height, true)
        smallMask.recycle()

        val w = source.width
        val h = source.height
        val srcPixels = IntArray(w * h)
        val mPixels = IntArray(w * h)
        source.getPixels(srcPixels, 0, w, 0, 0, w, h)
        fullMask.getPixels(mPixels, 0, w, 0, 0, w, h)
        fullMask.recycle()

        val outPixels = IntArray(w * h)
        for (i in 0 until w * h) {
            val a = (mPixels[i] ushr 24) and 0xFF
            outPixels[i] = (a shl 24) or (srcPixels[i] and 0x00FFFFFF)
        }
        Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun extractMaskFloats(raw: Any?): FloatArray {
        val out = FloatArray(INPUT_SIZE * INPUT_SIZE)
        @Suppress("UNCHECKED_CAST")
        when (raw) {
            is Array<*> -> {
                val batch = raw[0] as? Array<*> ?: return out
                val chan = batch[0] as? Array<*> ?: return out
                for (y in 0 until minOf(INPUT_SIZE, chan.size)) {
                    val row = chan[y] as? FloatArray ?: continue
                    row.copyInto(out, destinationOffset = y * INPUT_SIZE, startIndex = 0, endIndex = minOf(INPUT_SIZE, row.size))
                }
            }
            is FloatArray -> {
                raw.copyInto(out, 0, 0, minOf(out.size, raw.size))
            }
        }
        return out
    }

    fun close() {
        synchronized(this) {
            runCatching { cachedSession?.close() }
            cachedSession = null
        }
    }
}
