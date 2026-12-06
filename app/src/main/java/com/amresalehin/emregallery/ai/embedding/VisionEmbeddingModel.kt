package com.amresalehin.emregallery.ai.embedding

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Layer-1 dual-encoder ONNX vision+text embedding models for millisecond offline
 * gallery-wide semantic search and zero-shot auto-tagging.
 */
enum class VisionEmbeddingModel(
    val id: String,
    val title: String,
    val shortName: String,
    val approxSizeLabel: String,
    val imageSize: Int,
    val embeddingDim: Int,
    val maxSeqLen: Int,
    val visionOnnxFileName: String,
    val textOnnxFileName: String,
    val vocabFileName: String,
    val defaultBaseUrl: String,
    val meanRgb: FloatArray,
    val stdRgb: FloatArray
) {
    SIGLIP2_BASE_224(
        id = "siglip2_base_patch16_224_int8",
        title = "SigLIP 2 Base (224px · INT8)",
        shortName = "SigLIP 2 Base",
        approxSizeLabel = "~110 MB",
        imageSize = 224,
        embeddingDim = 768,
        maxSeqLen = 64,
        visionOnnxFileName = "vision_model_quantized.onnx",
        textOnnxFileName = "text_model_quantized.onnx",
        vocabFileName = "vocab.txt",
        defaultBaseUrl = "https://huggingface.co/onnx-community/siglip2-base-patch16-224-ONNX/resolve/main/onnx",
        meanRgb = floatArrayOf(0.5f, 0.5f, 0.5f),
        stdRgb = floatArrayOf(0.5f, 0.5f, 0.5f)
    ),
    MOBILECLIP2_S2(
        id = "mobileclip2_s2_int8",
        title = "MobileCLIP2 S2 (256px · INT8)",
        shortName = "MobileCLIP2 S2",
        approxSizeLabel = "~90 MB",
        imageSize = 256,
        embeddingDim = 512,
        maxSeqLen = 77,
        visionOnnxFileName = "vision_model_int8.onnx",
        textOnnxFileName = "text_model_int8.onnx",
        vocabFileName = "vocab.txt",
        defaultBaseUrl = "https://huggingface.co/onnx-community/mobileclip2-s2-ONNX/resolve/main/onnx",
        meanRgb = floatArrayOf(0.0f, 0.0f, 0.0f),
        stdRgb = floatArrayOf(1.0f, 1.0f, 1.0f)
    );

    companion object {
        val DEFAULT: VisionEmbeddingModel = SIGLIP2_BASE_224

        fun fromId(id: String?): VisionEmbeddingModel =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: DEFAULT
    }
}

object VisionEmbeddingModelManager {
    const val STORAGE_SUBPATH = "models/vision_embeddings"
    private const val PREFS_NAME = "vision_embedding_prefs"
    private const val KEY_SELECTED_MODEL = "selected_model_id"
    private const val MIN_ONNX_BYTES = 16L * 1024L

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun getRootDir(context: Context): File =
        File(context.applicationContext.filesDir, STORAGE_SUBPATH)

    fun getModelDir(context: Context, model: VisionEmbeddingModel): File =
        File(getRootDir(context), model.id)

    fun visionModelFile(context: Context, model: VisionEmbeddingModel): File =
        File(getModelDir(context, model), model.visionOnnxFileName)

    fun textModelFile(context: Context, model: VisionEmbeddingModel): File =
        File(getModelDir(context, model), model.textOnnxFileName)

    fun vocabFile(context: Context, model: VisionEmbeddingModel): File =
        File(getModelDir(context, model), model.vocabFileName)

    fun getSelectedModel(context: Context): VisionEmbeddingModel {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return VisionEmbeddingModel.fromId(prefs.getString(KEY_SELECTED_MODEL, VisionEmbeddingModel.DEFAULT.id))
    }

    fun setSelectedModel(context: Context, model: VisionEmbeddingModel) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SELECTED_MODEL, model.id).apply()
    }

    fun isModelInstalled(context: Context, model: VisionEmbeddingModel = getSelectedModel(context)): Boolean {
        val vision = visionModelFile(context, model)
        val text = textModelFile(context, model)
        return vision.isFile && vision.length() >= MIN_ONNX_BYTES &&
            text.isFile && text.length() >= MIN_ONNX_BYTES
    }

    fun deleteModel(context: Context, model: VisionEmbeddingModel): Boolean {
        VisionEmbeddingEngine.release()
        return getModelDir(context, model).deleteRecursively()
    }

    fun downloadModel(
        context: Context,
        model: VisionEmbeddingModel,
        onProgress: ((downloadedBytes: Long, totalBytes: Long, stage: String) -> Unit)? = null
    ) {
        val dir = getModelDir(context, model)
        if (!dir.exists() && !dir.mkdirs()) {
            error("Could not create vision embedding model directory.")
        }
        downloadFile(
            urlString = "${model.defaultBaseUrl}/${model.visionOnnxFileName}",
            destination = visionModelFile(context, model),
            stage = "Downloading ${model.shortName} vision encoder…",
            onProgress = onProgress
        )
        downloadFile(
            urlString = "${model.defaultBaseUrl}/${model.textOnnxFileName}",
            destination = textModelFile(context, model),
            stage = "Downloading ${model.shortName} text encoder…",
            onProgress = onProgress
        )
        runCatching {
            downloadFile(
                urlString = "${model.defaultBaseUrl.substringBeforeLast("/onnx")}/${model.vocabFileName}",
                destination = vocabFile(context, model),
                stage = "Downloading ${model.shortName} vocabulary…",
                onProgress = onProgress
            )
        }
    }

    private fun downloadFile(
        urlString: String,
        destination: File,
        stage: String,
        onProgress: ((Long, Long, String) -> Unit)?
    ) {
        if (destination.isFile && destination.length() >= MIN_ONNX_BYTES) return
        val partFile = File(destination.parentFile, "${destination.name}.part")
        val request = Request.Builder().url(urlString).build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Download failed (HTTP ${response.code}) for $urlString")
            val body = response.body ?: error("Empty download body for $urlString")
            val total = body.contentLength().coerceAtLeast(0L)
            var downloaded = 0L
            body.byteStream().use { input ->
                FileOutputStream(partFile).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        onProgress?.invoke(downloaded, total, stage)
                    }
                }
            }
        }
        if (destination.exists()) destination.delete()
        check(partFile.renameTo(destination)) { "Could not finalize ${destination.name}" }
    }
}
