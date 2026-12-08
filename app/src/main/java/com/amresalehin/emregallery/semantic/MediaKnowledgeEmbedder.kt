package com.amresalehin.emregallery.semantic

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.LruCache
import java.nio.LongBuffer
import java.util.Locale

/**
 * On-device dense text embedding engine powered by `Xenova/all-MiniLM-L6-v2`
 * (`onnx/model_quantized.onnx`, ~23 MB) via ONNX Runtime.
 *
 * Produces L2-normalized 384-dim sentence embeddings using attention-mask mean pooling
 * so every media item's unified knowledge document (and every user question) lives in
 * the same local vector space.
 */
object MediaKnowledgeEmbedder {

    private val lock = Any()
    @Volatile private var session: OrtSession? = null
    @Volatile private var tokenizer: WordPieceTokenizer? = null
    private val queryCache = object : LruCache<String, FloatArray>(32) {}

    private fun getOrCreateSession(context: Context): OrtSession {
        session?.let { return it }
        synchronized(lock) {
            session?.let { return it }
            val modelFile = SemanticModelManager.getTextEmbedderModelFile(context)
            check(modelFile.isFile) { "Knowledge embedding model (all-MiniLM-L6-v2) is not installed." }
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            return try {
                env.createSession(modelFile.absolutePath, opts).also { session = it }
            } finally {
                opts.close()
            }
        }
    }

    private fun getOrCreateTokenizer(context: Context): WordPieceTokenizer {
        tokenizer?.let { return it }
        synchronized(lock) {
            tokenizer?.let { return it }
            val vocabFile = SemanticModelManager.getTextEmbedderVocabFile(context)
            check(vocabFile.isFile) { "Knowledge embedding vocab.txt is not installed." }
            return WordPieceTokenizer.fromVocabFile(vocabFile, SemanticSearchConstants.KNOWLEDGE_MAX_TOKENS)
                .also { tokenizer = it }
        }
    }

    fun embedQuery(context: Context, query: String): FloatArray? {
        val normalized = query.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty() || !SemanticModelManager.isKnowledgeModelInstalled(context)) return null
        queryCache.get(normalized)?.let { return it }
        val vec = embedText(context, normalized) ?: return null
        queryCache.put(normalized, vec)
        return vec
    }

    fun embedText(context: Context, text: String): FloatArray? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !SemanticModelManager.isKnowledgeModelInstalled(context)) return null

        val tok = getOrCreateTokenizer(context)
        val ortSession = getOrCreateSession(context)
        val encoded = tok.tokenize(trimmed)
        val seqLen = encoded.inputIds.size.toLong()
        val env = OrtEnvironment.getEnvironment()

        val inputIdsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.inputIds), longArrayOf(1L, seqLen))
        val attentionMaskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.attentionMask), longArrayOf(1L, seqLen))
        val tokenTypeIdsTensor = if ("token_type_ids" in ortSession.inputNames) {
            OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.tokenTypeIds), longArrayOf(1L, seqLen))
        } else null

        return try {
            val inputs = HashMap<String, OnnxTensor>(3)
            inputs["input_ids"] = inputIdsTensor
            if ("attention_mask" in ortSession.inputNames) {
                inputs["attention_mask"] = attentionMaskTensor
            }
            if (tokenTypeIdsTensor != null) {
                inputs["token_type_ids"] = tokenTypeIdsTensor
            }

            ortSession.run(inputs).use { results ->
                val outName = when {
                    "last_hidden_state" in ortSession.outputNames -> "last_hidden_state"
                    else -> ortSession.outputNames.first()
                }
                val raw = results.get(outName).get().value
                val pooled = meanPool(raw, encoded.attentionMask)
                SemanticVectorMath.l2Normalize(pooled)
            }
        } finally {
            inputIdsTensor.close()
            attentionMaskTensor.close()
            tokenTypeIdsTensor?.close()
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun meanPool(outputValue: Any?, attentionMask: LongArray): FloatArray {
        val batch = outputValue as? Array<*> ?: error("Unexpected MiniLM output tensor type: ${outputValue?.javaClass?.name}")
        val seq = batch.firstOrNull() as? Array<FloatArray>
            ?: error("Unexpected MiniLM 3D sequence shape")
        if (seq.isEmpty()) return FloatArray(SemanticSearchConstants.KNOWLEDGE_EMBEDDING_DIM)
        val dim = seq[0].size
        val sum = FloatArray(dim)
        var count = 0f
        val limit = minOf(seq.size, attentionMask.size)
        for (t in 0 until limit) {
            if (attentionMask[t] != 0L) {
                val vec = seq[t]
                for (d in 0 until dim) {
                    sum[d] += vec[d]
                }
                count += 1f
            }
        }
        val denom = count.coerceAtLeast(1f)
        for (d in 0 until dim) {
            sum[d] /= denom
        }
        return sum
    }

    fun close() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
            tokenizer = null
            queryCache.evictAll()
        }
    }
}
