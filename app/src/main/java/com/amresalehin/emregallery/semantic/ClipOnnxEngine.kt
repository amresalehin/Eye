package com.amresalehin.emregallery.semantic

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.min

/**
 * On-device visual-semantic inference engine powered by ONNX Runtime.
 * Supports both:
 * - [SemanticModelProfile.FAST]: OpenAI CLIP ViT-B/32 (224x224 center-crop, 512-dim, BPE)
 * - [SemanticModelProfile.ACCURATE_MULTILINGUAL]: Google SigLIP 2 Base (384x384, 768-dim, multilingual Gemma SentencePiece)
 *
 * Vision and text sessions are loaded lazily and independently so searching only loads
 * the text encoder and background indexing releases the vision encoder when finished.
 */
object ClipOnnxEngine {

    private val lock = Any()
    @Volatile private var activeVisionProfile: SemanticModelProfile? = null
    @Volatile private var activeTextProfile: SemanticModelProfile? = null
    @Volatile private var activeTokenizerProfile: SemanticModelProfile? = null
    @Volatile private var visionSession: OrtSession? = null
    @Volatile private var textSession: OrtSession? = null
    @Volatile private var clipTokenizer: ClipBpeTokenizer? = null
    @Volatile private var hfTokenizer: HuggingFaceTokenizer? = null

    private val textEmbeddingCache = object : LruCache<String, FloatArray>(32) {}

    private fun createSessionOptions(): OrtSession.SessionOptions {
        return OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
    }

    private fun getOrCreateVisionSession(context: Context, profile: SemanticModelProfile): OrtSession {
        if (activeVisionProfile == profile) {
            visionSession?.let { return it }
        }
        synchronized(lock) {
            if (activeVisionProfile == profile) {
                visionSession?.let { return it }
            } else {
                runCatching { visionSession?.close() }
                visionSession = null
            }
            val file = SemanticModelManager.getVisionModelFile(context, profile)
            check(file.isFile) { "${profile.displayName} vision model is not installed." }
            val env = OrtEnvironment.getEnvironment()
            val opts = createSessionOptions()
            return try {
                env.createSession(file.absolutePath, opts).also {
                    visionSession = it
                    activeVisionProfile = profile
                }
            } finally {
                opts.close()
            }
        }
    }

    private fun getOrCreateTextSession(context: Context, profile: SemanticModelProfile): OrtSession {
        if (activeTextProfile == profile) {
            textSession?.let { return it }
        }
        synchronized(lock) {
            if (activeTextProfile == profile) {
                textSession?.let { return it }
            } else {
                runCatching { textSession?.close() }
                textSession = null
            }
            val file = SemanticModelManager.getTextModelFile(context, profile)
            check(file.isFile) { "${profile.displayName} text model is not installed." }
            val env = OrtEnvironment.getEnvironment()
            val opts = createSessionOptions()
            return try {
                env.createSession(file.absolutePath, opts).also {
                    textSession = it
                    activeTextProfile = profile
                }
            } finally {
                opts.close()
            }
        }
    }

    private fun getOrCreateClipTokenizer(context: Context, profile: SemanticModelProfile): ClipBpeTokenizer {
        if (activeTokenizerProfile == profile) {
            clipTokenizer?.let { return it }
        }
        synchronized(lock) {
            if (activeTokenizerProfile == profile) {
                clipTokenizer?.let { return it }
            }
            val vocabFile = SemanticModelManager.getVocabFile(context, profile)
            val mergesFile = SemanticModelManager.getMergesFile(context, profile)
            check(vocabFile.isFile && mergesFile.isFile) { "CLIP tokenizer files are not installed." }
            hfTokenizer = null
            activeTokenizerProfile = profile
            return ClipBpeTokenizer.fromFiles(vocabFile, mergesFile).also { clipTokenizer = it }
        }
    }

    private fun getOrCreateHfTokenizer(context: Context, profile: SemanticModelProfile): HuggingFaceTokenizer {
        if (activeTokenizerProfile == profile) {
            hfTokenizer?.let { return it }
        }
        synchronized(lock) {
            if (activeTokenizerProfile == profile) {
                hfTokenizer?.let { return it }
            }
            val tokFile = SemanticModelManager.getVisionTokenizerJsonFile(context, profile)
            check(tokFile.isFile) { "SigLIP 2 tokenizer.json is not installed." }
            clipTokenizer = null
            activeTokenizerProfile = profile
            return HuggingFaceTokenizer.fromFile(tokFile).also { hfTokenizer = it }
        }
    }

    fun encodeText(
        context: Context,
        query: String,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): FloatArray? {
        val normalized = query.trim().lowercase(java.util.Locale.ROOT)
        if (normalized.isEmpty() || !SemanticModelManager.isInstalled(context, profile)) return null
        val cacheKey = "${profile.id}:$normalized"
        textEmbeddingCache.get(cacheKey)?.let { return it }

        val session = getOrCreateTextSession(context, profile)
        val inputIds: LongArray
        val attentionMask: LongArray
        when (profile.visionTokenizerType) {
            SemanticTokenizerType.CLIP_BPE -> {
                val encoded = getOrCreateClipTokenizer(context, profile).tokenize(normalized)
                inputIds = encoded.inputIds
                attentionMask = encoded.attentionMask
            }
            SemanticTokenizerType.HUGGINGFACE_JSON -> {
                val encoded = getOrCreateHfTokenizer(context, profile).tokenizeSiglip2(normalized, profile.visionMaxTokens)
                inputIds = encoded.inputIds
                attentionMask = encoded.attentionMask
            }
            SemanticTokenizerType.WORDPIECE -> error("Unsupported vision tokenizer type")
        }

        val env = OrtEnvironment.getEnvironment()
        val seqLen = inputIds.size.toLong()

        val inputIdsTensor = OnnxTensor.createTensor(
            env,
            LongBuffer.wrap(inputIds),
            longArrayOf(1L, seqLen)
        )
        val attentionMaskTensor = if ("attention_mask" in session.inputNames) {
            OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(attentionMask),
                longArrayOf(1L, seqLen)
            )
        } else {
            null
        }

        return try {
            val inputs = HashMap<String, OnnxTensor>(2)
            val idsInputName = when {
                "input_ids" in session.inputNames -> "input_ids"
                else -> session.inputNames.first()
            }
            inputs[idsInputName] = inputIdsTensor
            if (attentionMaskTensor != null) {
                inputs["attention_mask"] = attentionMaskTensor
            }

            session.run(inputs).use { results ->
                val outName = when {
                    "text_embeds" in session.outputNames -> "text_embeds"
                    "pooler_output" in session.outputNames -> "pooler_output"
                    else -> session.outputNames.first()
                }
                val raw = extractEmbeddingVector(results.get(outName).get().value)
                val l2 = SemanticVectorMath.l2Normalize(raw)
                textEmbeddingCache.put(cacheKey, l2)
                l2
            }
        } finally {
            inputIdsTensor.close()
            attentionMaskTensor?.close()
        }
    }

    fun encodeImageUri(
        context: Context,
        uri: Uri,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): FloatArray? {
        val bitmap = decodePreparedBitmap(
            context = context,
            uri = uri,
            targetSize = profile.imageSize,
            centerCrop = profile.centerCropImage
        ) ?: return null
        return try {
            encodeImageBitmap(context, bitmap, profile)
        } finally {
            bitmap.recycle()
        }
    }

    fun encodeImageBitmap(
        context: Context,
        bitmap: Bitmap,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): FloatArray {
        val targetSize = profile.imageSize
        val prepared = if (bitmap.width == targetSize && bitmap.height == targetSize) {
            bitmap
        } else if (profile.centerCropImage) {
            centerCropAndScale(bitmap, targetSize)
        } else {
            Bitmap.createScaledBitmap(bitmap, targetSize, targetSize, true)
        }
        val shouldRecyclePrepared = prepared !== bitmap

        val floatInput = preprocessImage(prepared, profile.imageMean, profile.imageStd)
        if (shouldRecyclePrepared) prepared.recycle()

        val session = getOrCreateVisionSession(context, profile)
        val env = OrtEnvironment.getEnvironment()
        val size = targetSize.toLong()
        val tensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(floatInput),
            longArrayOf(1L, 3L, size, size)
        )

        return try {
            val inputName = when {
                "pixel_values" in session.inputNames -> "pixel_values"
                else -> session.inputNames.first()
            }
            session.run(mapOf(inputName to tensor)).use { results ->
                val outName = when {
                    "image_embeds" in session.outputNames -> "image_embeds"
                    "pooler_output" in session.outputNames -> "pooler_output"
                    else -> session.outputNames.first()
                }
                val raw = extractEmbeddingVector(results.get(outName).get().value)
                SemanticVectorMath.l2Normalize(raw)
            }
        } finally {
            tensor.close()
        }
    }

    fun closeVisionSession() {
        synchronized(lock) {
            runCatching { visionSession?.close() }
            visionSession = null
            activeVisionProfile = null
        }
    }

    fun closeAll() {
        synchronized(lock) {
            runCatching { visionSession?.close() }
            runCatching { textSession?.close() }
            visionSession = null
            textSession = null
            clipTokenizer = null
            hfTokenizer = null
            activeVisionProfile = null
            activeTextProfile = null
            activeTokenizerProfile = null
            textEmbeddingCache.evictAll()
        }
    }

    private fun preprocessImage(bitmap: Bitmap, mean: FloatArray, std: FloatArray): FloatArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val planeSize = w * h
        val output = FloatArray(3 * planeSize)
        val meanR = mean[0]
        val meanG = mean[1]
        val meanB = mean[2]
        val stdR = std[0]
        val stdG = std[1]
        val stdB = std[2]

        for (i in 0 until planeSize) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xFF) / 255.0f
            val g = ((p shr 8) and 0xFF) / 255.0f
            val b = (p and 0xFF) / 255.0f
            output[i] = (r - meanR) / stdR
            output[planeSize + i] = (g - meanG) / stdG
            output[2 * planeSize + i] = (b - meanB) / stdB
        }
        return output
    }

    private fun decodePreparedBitmap(
        context: Context,
        uri: Uri,
        targetSize: Int,
        centerCrop: Boolean
    ): Bitmap? {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        val minDim = min(bounds.outWidth, bounds.outHeight)
        while (minDim / (sampleSize * 2) >= targetSize) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: return null

        val rotation = runCatching {
            cr.openInputStream(uri)?.use { input ->
                when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)

        val oriented = if (rotation != 0f) {
            val matrix = Matrix().apply { postRotate(rotation) }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated !== decoded) decoded.recycle()
            rotated
        } else {
            decoded
        }

        val resized = if (centerCrop) {
            centerCropAndScale(oriented, targetSize)
        } else if (oriented.width == targetSize && oriented.height == targetSize) {
            oriented
        } else {
            Bitmap.createScaledBitmap(oriented, targetSize, targetSize, true)
        }
        if (resized !== oriented) oriented.recycle()
        return resized
    }

    private fun centerCropAndScale(src: Bitmap, targetSize: Int): Bitmap {
        val side = min(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        val square = if (src.width == src.height) {
            src
        } else {
            Bitmap.createBitmap(src, x, y, side, side)
        }
        val scaled = if (square.width == targetSize && square.height == targetSize) {
            square
        } else {
            Bitmap.createScaledBitmap(square, targetSize, targetSize, true)
        }
        if (square !== src && square !== scaled) {
            square.recycle()
        }
        return scaled
    }

    private fun extractEmbeddingVector(value: Any?): FloatArray {
        return when (value) {
            is FloatArray -> value
            is Array<*> -> {
                val first = value.firstOrNull()
                when (first) {
                    is FloatArray -> first
                    is Array<*> -> (first.firstOrNull() as? FloatArray)
                        ?: error("Unexpected 3D ONNX output tensor type")
                    else -> error("Unexpected ONNX output tensor element: ${first?.javaClass?.name}")
                }
            }
            else -> error("Unexpected ONNX output tensor type: ${value?.javaClass?.name}")
        }
    }
}
