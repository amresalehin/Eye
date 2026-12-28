package com.amresalehin.emregallery.ai.embeddings

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.math.min
import com.amresalehin.emregallery.ai.constellation.*

/**
 * On-device visual-semantic inference engine powered by ONNX Runtime.
 * Supports both:
 * - [SemanticModelProfile.FAST]: OpenAI CLIP ViT-B/32 (224x224 center-crop, 512-dim, BPE)
 * - [SemanticModelProfile.ACCURATE_MULTILINGUAL]: Google SigLIP 2 Base (384x384, 768-dim, multilingual Gemma SentencePiece)
 *
 * Vision and text sessions are loaded lazily and independently so searching only loads
 * the text encoder and background indexing releases the vision encoder when finished.
 * All native [OrtSession] runs are protected by a [ReentrantReadWriteLock] so concurrent
 * `close*()` or profile switches never cause use-after-close native crashes.
 */
object ClipOnnxEngine {

    private val sessionLock = ReentrantReadWriteLock()
    private val tokenizerLock = Any()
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

    private inline fun <T> withVisionSession(
        context: Context,
        profile: SemanticModelProfile,
        block: (OrtSession) -> T
    ): T {
        val readLock = sessionLock.readLock()
        val writeLock = sessionLock.writeLock()

        readLock.lock()
        var session = if (activeVisionProfile == profile) visionSession else null
        if (session == null) {
            readLock.unlock()
            writeLock.lock()
            try {
                if (activeVisionProfile == profile && visionSession != null) {
                    session = visionSession
                } else {
                    runCatching { visionSession?.close() }
                    visionSession = null
                    activeVisionProfile = null
                    val file = SemanticModelManager.getVisionModelFile(context, profile)
                    check(file.isFile) { "${profile.displayName} vision model is not installed." }
                    val env = OrtEnvironment.getEnvironment()
                    val opts = createSessionOptions()
                    session = try {
                        env.createSession(file.absolutePath, opts).also {
                            visionSession = it
                            activeVisionProfile = profile
                        }
                    } finally {
                        opts.close()
                    }
                }
                // Safe lock downgrade: acquire readLock before releasing writeLock
                readLock.lock()
            } finally {
                writeLock.unlock()
            }
        }
        return try {
            block(checkNotNull(session))
        } finally {
            readLock.unlock()
        }
    }

    private inline fun <T> withTextSession(
        context: Context,
        profile: SemanticModelProfile,
        block: (OrtSession) -> T
    ): T {
        val readLock = sessionLock.readLock()
        val writeLock = sessionLock.writeLock()

        readLock.lock()
        var session = if (activeTextProfile == profile) textSession else null
        if (session == null) {
            readLock.unlock()
            writeLock.lock()
            try {
                if (activeTextProfile == profile && textSession != null) {
                    session = textSession
                } else {
                    runCatching { textSession?.close() }
                    textSession = null
                    activeTextProfile = null
                    val file = SemanticModelManager.getTextModelFile(context, profile)
                    check(file.isFile) { "${profile.displayName} text model is not installed." }
                    val env = OrtEnvironment.getEnvironment()
                    val opts = createSessionOptions()
                    session = try {
                        env.createSession(file.absolutePath, opts).also {
                            textSession = it
                            activeTextProfile = profile
                        }
                    } finally {
                        opts.close()
                    }
                }
                readLock.lock()
            } finally {
                writeLock.unlock()
            }
        }
        return try {
            block(checkNotNull(session))
        } finally {
            readLock.unlock()
        }
    }

    private fun getOrCreateClipTokenizer(context: Context, profile: SemanticModelProfile): ClipBpeTokenizer {
        if (activeTokenizerProfile == profile) {
            clipTokenizer?.let { return it }
        }
        synchronized(tokenizerLock) {
            if (activeTokenizerProfile == profile) {
                clipTokenizer?.let { return it }
            }
            val vocabFile = SemanticModelManager.getVocabFile(context, profile)
            val mergesFile = SemanticModelManager.getMergesFile(context, profile)
            check(vocabFile.isFile && mergesFile.isFile) { "CLIP tokenizer files are not installed." }
            val loaded = ClipBpeTokenizer.fromFiles(vocabFile, mergesFile)
            hfTokenizer = null
            clipTokenizer = loaded
            activeTokenizerProfile = profile
            return loaded
        }
    }

    private fun getOrCreateHfTokenizer(context: Context, profile: SemanticModelProfile): HuggingFaceTokenizer {
        if (activeTokenizerProfile == profile) {
            hfTokenizer?.let { return it }
        }
        synchronized(tokenizerLock) {
            if (activeTokenizerProfile == profile) {
                hfTokenizer?.let { return it }
            }
            val tokFile = SemanticModelManager.getVisionTokenizerJsonFile(context, profile)
            check(tokFile.isFile) { "SigLIP 2 tokenizer.json is not installed." }
            val loaded = HuggingFaceTokenizer.fromFile(tokFile)
            clipTokenizer = null
            hfTokenizer = loaded
            activeTokenizerProfile = profile
            return loaded
        }
    }

    /**
     * Wraps bare 1–2 word ASCII concept queries (e.g., "dog", "beach sunset") in a caption-style
     * prompt to match CLIP / SigLIP 2 zero-shot training distributions, while leaving longer
     * phrases and non-ASCII multilingual queries untouched.
     */
    internal fun formatVisualQueryPrompt(normalizedQuery: String): String {
        if (normalizedQuery.isEmpty()) return normalizedQuery
        val isPureAscii = normalizedQuery.all { it.code < 128 }
        if (!isPureAscii) return normalizedQuery
        if (normalizedQuery.startsWith("a photo") ||
            normalizedQuery.startsWith("photo of") ||
            normalizedQuery.startsWith("picture of") ||
            normalizedQuery.startsWith("image of")
        ) {
            return normalizedQuery
        }
        val words = normalizedQuery.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val hasOnlySimpleWords = words.size in 1..2 && normalizedQuery.all { it.isLetterOrDigit() || it == ' ' || it == '-' }
        return if (hasOnlySimpleWords) "a photo of $normalizedQuery" else normalizedQuery
    }

    fun encodeText(
        context: Context,
        query: String,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): FloatArray? {
        val normalized = query.trim().lowercase(java.util.Locale.ROOT)
        if (normalized.isEmpty() || !SemanticModelManager.isInstalled(context, profile)) return null
        val cacheKey = "${profile.id}:$normalized"
        textEmbeddingCache.get(cacheKey)?.let { return it.copyOf() }

        val promptText = if (profile.usePhotoPromptTemplate) {
            formatVisualQueryPrompt(normalized)
        } else {
            normalized
        }
        val inputIds: LongArray
        val attentionMask: LongArray
        when (profile.visionTokenizerType) {
            SemanticTokenizerType.CLIP_BPE -> {
                val encoded = getOrCreateClipTokenizer(context, profile).tokenize(promptText)
                inputIds = encoded.inputIds
                attentionMask = encoded.attentionMask
            }
            SemanticTokenizerType.HUGGINGFACE_JSON -> {
                val encoded = getOrCreateHfTokenizer(context, profile).tokenizeSiglip2(promptText, profile.visionMaxTokens)
                inputIds = encoded.inputIds
                attentionMask = encoded.attentionMask
            }
            SemanticTokenizerType.WORDPIECE -> error("Unsupported vision tokenizer type")
        }

        val env = OrtEnvironment.getEnvironment()
        val seqLen = inputIds.size.toLong()

        return withTextSession(context, profile) { session ->
            OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(inputIds),
                longArrayOf(1L, seqLen)
            ).use { inputIdsTensor ->
                val attentionMaskTensor = if ("attention_mask" in session.inputNames) {
                    OnnxTensor.createTensor(
                        env,
                        LongBuffer.wrap(attentionMask),
                        longArrayOf(1L, seqLen)
                    )
                } else {
                    null
                }

                try {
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
                        val raw = extractEmbeddingVector(results.get(outName).get().value, outName)
                        val l2 = SemanticVectorMath.l2Normalize(raw)
                        textEmbeddingCache.put(cacheKey, l2.copyOf())
                        l2
                    }
                } finally {
                    attentionMaskTensor?.close()
                }
            }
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

        val floatInput = try {
            preprocessImage(prepared, profile.imageMean, profile.imageStd)
        } finally {
            if (shouldRecyclePrepared) prepared.recycle()
        }

        val env = OrtEnvironment.getEnvironment()
        val size = targetSize.toLong()

        return withVisionSession(context, profile) { session ->
            val tensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(floatInput),
                longArrayOf(1L, 3L, size, size)
            )
            try {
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
                    val raw = extractEmbeddingVector(results.get(outName).get().value, outName)
                    SemanticVectorMath.l2Normalize(raw)
                }
            } finally {
                tensor.close()
            }
        }
    }

    fun closeVisionSession() {
        val writeLock = sessionLock.writeLock()
        writeLock.lock()
        try {
            runCatching { visionSession?.close() }
            visionSession = null
            activeVisionProfile = null
        } finally {
            writeLock.unlock()
        }
    }

    fun closeIfProfile(profile: SemanticModelProfile) {
        val writeLock = sessionLock.writeLock()
        writeLock.lock()
        try {
            if (activeVisionProfile == profile) {
                runCatching { visionSession?.close() }
                visionSession = null
                activeVisionProfile = null
            }
            if (activeTextProfile == profile) {
                runCatching { textSession?.close() }
                textSession = null
                activeTextProfile = null
                textEmbeddingCache.evictAll()
            }
        } finally {
            writeLock.unlock()
        }
        synchronized(tokenizerLock) {
            if (activeTokenizerProfile == profile) {
                clipTokenizer = null
                hfTokenizer = null
                activeTokenizerProfile = null
            }
        }
    }

    fun closeAll() {
        val writeLock = sessionLock.writeLock()
        writeLock.lock()
        try {
            runCatching { visionSession?.close() }
            runCatching { textSession?.close() }
            visionSession = null
            textSession = null
            activeVisionProfile = null
            activeTextProfile = null
            textEmbeddingCache.evictAll()
        } finally {
            writeLock.unlock()
        }
        synchronized(tokenizerLock) {
            clipTokenizer = null
            hfTokenizer = null
            activeTokenizerProfile = null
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
        // Reuse the established 4-tier FaceImageDecoder pipeline (file://, Android 9+ ImageDecoder
        // with HEIC/AVIF/WebP + full EXIF orientation/mirroring + ARGB_8888, ParcelFileDescriptor,
        // and buffered stream fallback). Request 2x targetSize so power-of-2 sampleSize never
        // undersamples the shorter edge below targetSize prior to center-crop / resize.
        val oriented = FaceImageDecoder.decodeOrientedImage(
            context = context,
            uri = uri,
            maxDimension = targetSize * 2
        )?.bitmap ?: return null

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

    private fun extractEmbeddingVector(value: Any?, outputName: String): FloatArray {
        return when (value) {
            is FloatArray -> value
            is Array<*> -> {
                val first = value.firstOrNull()
                when (first) {
                    is FloatArray -> first
                    is Array<*> -> {
                        if (first.size == 1 && first[0] is FloatArray) {
                            first[0] as FloatArray
                        } else {
                            error(
                                "Unexpected unpooled 3D ONNX output '$outputName' with sequence length ${first.size}; " +
                                    "expected pooled [1, dim] embedding."
                            )
                        }
                    }
                    else -> error("Unexpected ONNX output '$outputName' element: ${first?.javaClass?.name}")
                }
            }
            else -> error("Unexpected ONNX output '$outputName' type: ${value?.javaClass?.name}")
        }
    }
}
