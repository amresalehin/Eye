package com.amresalehin.emregallery.ai.embedding

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.amresalehin.emregallery.face.FaceImageDecoder
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

interface VisionEmbeddingBackend {
    fun isAvailable(context: Context, model: VisionEmbeddingModel): Boolean
    fun encodeImage(context: Context, bitmap: Bitmap, model: VisionEmbeddingModel): FloatArray
    fun encodeText(context: Context, text: String, model: VisionEmbeddingModel): FloatArray
    fun release() {}
}

/**
 * ONNX Runtime dual-encoder backend for MobileCLIP2 / SigLIP 2 (INT8).
 * Capped to 2 intra-op / 1 inter-op threads to match PP-OCRv5's low thermal/RAM profile.
 */
object OnnxVisionEmbeddingBackend : VisionEmbeddingBackend {
    private val sessionLock = Any()
    private val visionSessions = ConcurrentHashMap<String, OrtSession>()
    private val textSessions = ConcurrentHashMap<String, OrtSession>()
    private val vocabMaps = ConcurrentHashMap<String, Map<String, Long>>()

    override fun isAvailable(context: Context, model: VisionEmbeddingModel): Boolean =
        VisionEmbeddingModelManager.isModelInstalled(context, model)

    private fun createSessionOptions(): OrtSession.SessionOptions =
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        }

    private fun getOrCreateVisionSession(context: Context, model: VisionEmbeddingModel): OrtSession {
        visionSessions[model.id]?.let { return it }
        synchronized(sessionLock) {
            visionSessions[model.id]?.let { return it }
            val file = VisionEmbeddingModelManager.visionModelFile(context, model)
            require(file.isFile) { "Vision encoder ${model.shortName} is not installed." }
            val env = OrtEnvironment.getEnvironment()
            return createSessionOptions().use { opts ->
                env.createSession(file.absolutePath, opts).also { visionSessions[model.id] = it }
            }
        }
    }

    private fun getOrCreateTextSession(context: Context, model: VisionEmbeddingModel): OrtSession {
        textSessions[model.id]?.let { return it }
        synchronized(sessionLock) {
            textSessions[model.id]?.let { return it }
            val file = VisionEmbeddingModelManager.textModelFile(context, model)
            require(file.isFile) { "Text encoder ${model.shortName} is not installed." }
            val env = OrtEnvironment.getEnvironment()
            return createSessionOptions().use { opts ->
                env.createSession(file.absolutePath, opts).also { textSessions[model.id] = it }
            }
        }
    }

    private fun getOrLoadVocab(context: Context, model: VisionEmbeddingModel): Map<String, Long> {
        vocabMaps[model.id]?.let { return it }
        val file = VisionEmbeddingModelManager.vocabFile(context, model)
        val map = if (file.isFile) loadVocabFile(file) else emptyMap()
        vocabMaps[model.id] = map
        return map
    }

    private fun loadVocabFile(file: File): Map<String, Long> {
        val map = HashMap<String, Long>()
        file.useLines(Charsets.UTF_8) { lines ->
            lines.forEachIndexed { idx, line ->
                val token = line.trim()
                if (token.isNotEmpty() && token !in map) {
                    map[token] = idx.toLong()
                }
            }
        }
        return map
    }

    override fun encodeImage(context: Context, bitmap: Bitmap, model: VisionEmbeddingModel): FloatArray {
        val session = getOrCreateVisionSession(context, model)
        val size = model.imageSize
        val resized = if (bitmap.width == size && bitmap.height == size) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, size, size, true)
        }
        val pixels = IntArray(size * size)
        try {
            resized.getPixels(pixels, 0, size, 0, 0, size, size)
        } finally {
            if (resized !== bitmap) resized.recycle()
        }

        val plane = size * size
        val floatData = FloatArray(3 * plane)
        val mean = model.meanRgb
        val std = model.stdRgb
        for (i in 0 until plane) {
            val px = pixels[i]
            val r = ((px shr 16) and 0xFF) / 255f
            val g = ((px shr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            floatData[i] = (r - mean[0]) / std[0]
            floatData[plane + i] = (g - mean[1]) / std[1]
            floatData[2 * plane + i] = (b - mean[2]) / std[2]
        }

        val env = OrtEnvironment.getEnvironment()
        val inputName = session.inputNames.first()
        OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(floatData),
            longArrayOf(1L, 3L, size.toLong(), size.toLong())
        ).use { inputTensor ->
            session.run(mapOf(inputName to inputTensor)).use { result ->
                return VisionEmbeddingStore.l2Normalize(extractEmbeddingVector(result[0].value, model.embeddingDim))
            }
        }
    }

    override fun encodeText(context: Context, text: String, model: VisionEmbeddingModel): FloatArray {
        val session = getOrCreateTextSession(context, model)
        val vocab = getOrLoadVocab(context, model)
        val seqLen = model.maxSeqLen
        val tokenIds = LongArray(seqLen)
        val attentionMask = LongArray(seqLen)

        val words = Regex("[\\p{L}\\p{N}]+")
            .findAll(text.lowercase(Locale.ROOT))
            .map { it.value }
            .toList()
        var pos = 0
        for (word in words) {
            if (pos >= seqLen) break
            val id = vocab[word] ?: vocab["▁$word"] ?: ((word.hashCode().toLong() and 0x7FFF) + 10L)
            tokenIds[pos] = id
            attentionMask[pos] = 1L
            pos++
        }
        if (pos == 0) {
            attentionMask[0] = 1L
        }

        val env = OrtEnvironment.getEnvironment()
        val inputs = LinkedHashMap<String, OnnxTensor>()
        try {
            val idName = session.inputNames.firstOrNull { it.contains("input", ignoreCase = true) }
                ?: session.inputNames.first()
            inputs[idName] = OnnxTensor.createTensor(env, LongBuffer.wrap(tokenIds), longArrayOf(1L, seqLen.toLong()))
            val maskName = session.inputNames.firstOrNull { it.contains("mask", ignoreCase = true) }
            if (maskName != null) {
                inputs[maskName] = OnnxTensor.createTensor(env, LongBuffer.wrap(attentionMask), longArrayOf(1L, seqLen.toLong()))
            }
            session.run(inputs).use { result ->
                return VisionEmbeddingStore.l2Normalize(extractEmbeddingVector(result[0].value, model.embeddingDim))
            }
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }

    override fun release() {
        synchronized(sessionLock) {
            visionSessions.values.forEach { runCatching { it.close() } }
            textSessions.values.forEach { runCatching { it.close() } }
            visionSessions.clear()
            textSessions.clear()
        }
    }

    private fun extractEmbeddingVector(rawOutput: Any?, fallbackDim: Int): FloatArray {
        return when (rawOutput) {
            is Array<*> -> {
                val first = rawOutput.firstOrNull()
                when (first) {
                    is FloatArray -> first
                    is Array<*> -> (first.firstOrNull() as? FloatArray) ?: FloatArray(fallbackDim)
                    else -> FloatArray(fallbackDim)
                }
            }
            is FloatArray -> rawOutput
            else -> FloatArray(fallbackDim)
        }
    }
}

/**
 * Coordinates local dual-encoder photo indexing, zero-shot auto-tagging, and
 * gallery-wide offline semantic search.
 */
object VisionEmbeddingEngine {

    const val DEFAULT_ZERO_SHOT_THRESHOLD = 0.24f
    const val DEFAULT_SEARCH_THRESHOLD = 0.22f
    private const val MAX_ZERO_SHOT_TAGS = 5

    val DEFAULT_ZERO_SHOT_TAGS: List<String> = listOf(
        "Receipt", "Document", "Screenshot", "Handwritten Notes", "Book Page",
        "Whiteboard", "Diagram", "ID Card", "Sunset", "Beach", "Mountain",
        "Food", "Coffee", "Portrait", "Group Photo", "Pet", "Car",
        "Architecture", "Cityscape", "Nature", "Flowers", "Night Sky",
        "Artwork", "Travel", "Indoor", "Outdoor"
    )

    @Volatile
    var customBackend: VisionEmbeddingBackend? = null

    private fun activeBackend(): VisionEmbeddingBackend = customBackend ?: OnnxVisionEmbeddingBackend

    fun isReady(
        context: Context,
        model: VisionEmbeddingModel = VisionEmbeddingModelManager.getSelectedModel(context)
    ): Boolean = activeBackend().isAvailable(context, model)

    fun indexImage(
        context: Context,
        uri: Uri,
        model: VisionEmbeddingModel = VisionEmbeddingModelManager.getSelectedModel(context),
        store: VisionEmbeddingStore = VisionEmbeddingStore.getInstance(context),
        tagBank: List<String> = DEFAULT_ZERO_SHOT_TAGS,
        zeroShotThreshold: Float = DEFAULT_ZERO_SHOT_THRESHOLD
    ): List<String>? {
        val backend = activeBackend()
        if (!backend.isAvailable(context, model)) return null

        val decoded = FaceImageDecoder.decodeOrientedImage(
            context = context,
            uri = uri,
            maxDimension = model.imageSize * 2
        ) ?: return null

        val imageVector = try {
            VisionEmbeddingStore.l2Normalize(backend.encodeImage(context, decoded.bitmap, model))
        } finally {
            decoded.bitmap.recycle()
        }

        val tagVectors = ensureTagBankEmbeddings(context, model, store, backend, tagBank)
        val matchedTags = tagVectors.entries
            .map { (tag, tagVec) -> tag to VisionEmbeddingStore.dotProduct(imageVector, tagVec) }
            .filter { it.second >= zeroShotThreshold }
            .sortedByDescending { it.second }
            .take(MAX_ZERO_SHOT_TAGS)
            .map { it.first }

        store.saveMediaEmbedding(
            mediaUri = uri.toString(),
            modelId = model.id,
            embedding = imageVector,
            zeroShotTags = matchedTags
        )
        return matchedTags
    }

    fun semanticSearch(
        context: Context,
        query: String,
        model: VisionEmbeddingModel = VisionEmbeddingModelManager.getSelectedModel(context),
        store: VisionEmbeddingStore = VisionEmbeddingStore.getInstance(context),
        topK: Int = 60,
        minScore: Float = DEFAULT_SEARCH_THRESHOLD
    ): Map<String, Float> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val backend = activeBackend()
        if (!backend.isAvailable(context, model)) return emptyMap()

        val queryVec = VisionEmbeddingStore.l2Normalize(backend.encodeText(context, trimmed, model))
        val hits = store.searchByVector(
            queryVector = queryVec,
            modelId = model.id,
            topK = topK,
            minScore = minScore
        )
        val result = LinkedHashMap<String, Float>(hits.size)
        for (hit in hits) {
            result[hit.mediaUri] = hit.score
        }
        return result
    }

    fun release() {
        customBackend?.release()
        OnnxVisionEmbeddingBackend.release()
    }

    private fun ensureTagBankEmbeddings(
        context: Context,
        model: VisionEmbeddingModel,
        store: VisionEmbeddingStore,
        backend: VisionEmbeddingBackend,
        tagBank: List<String>
    ): Map<String, FloatArray> {
        if (tagBank.isEmpty()) return emptyMap()
        val existing = store.loadTagEmbeddings(model.id)
        val missing = tagBank.filter { it !in existing }
        if (missing.isEmpty()) return existing

        val computed = LinkedHashMap<String, FloatArray>(missing.size)
        for (tag in missing) {
            computed[tag] = VisionEmbeddingStore.l2Normalize(backend.encodeText(context, tag, model))
        }
        store.saveTagEmbeddings(model.id, computed)
        return existing + computed
    }
}
