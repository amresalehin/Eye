package com.amresalehin.emregallery.semantic

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.LruCache
import java.nio.LongBuffer
import java.util.Locale

/**
 * On-device dense text embedding engine powered by ONNX Runtime.
 * Supports both:
 * - [SemanticModelProfile.FAST]: `Xenova/all-MiniLM-L6-v2` (384-dim, 256 tokens, WordPiece)
 * - [SemanticModelProfile.ACCURATE_MULTILINGUAL]: `Xenova/multilingual-e5-base` (768-dim, 512 tokens,
 *   100+ languages, SentencePiece Unigram with `query: ` / `passage: ` asymmetric prefixes)
 */
object MediaKnowledgeEmbedder {

    private val lock = Any()
    @Volatile private var activeProfile: SemanticModelProfile? = null
    @Volatile private var session: OrtSession? = null
    @Volatile private var wordPieceTokenizer: WordPieceTokenizer? = null
    @Volatile private var hfTokenizer: HuggingFaceTokenizer? = null
    private val queryCache = object : LruCache<String, FloatArray>(32) {}

    private fun getOrCreateSession(context: Context, profile: SemanticModelProfile): OrtSession {
        if (activeProfile == profile) {
            session?.let { return it }
        }
        synchronized(lock) {
            if (activeProfile == profile) {
                session?.let { return it }
            } else {
                runCatching { session?.close() }
                session = null
                wordPieceTokenizer = null
                hfTokenizer = null
            }
            val modelFile = SemanticModelManager.getTextEmbedderModelFile(context, profile)
            check(modelFile.isFile) { "Knowledge embedding model (${profile.knowledgeModelId}) is not installed." }
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            return try {
                env.createSession(modelFile.absolutePath, opts).also {
                    session = it
                    activeProfile = profile
                }
            } finally {
                opts.close()
            }
        }
    }

    private fun getOrCreateWordPieceTokenizer(context: Context, profile: SemanticModelProfile): WordPieceTokenizer {
        if (activeProfile == profile) {
            wordPieceTokenizer?.let { return it }
        }
        synchronized(lock) {
            if (activeProfile == profile) {
                wordPieceTokenizer?.let { return it }
            }
            val vocabFile = SemanticModelManager.getTextEmbedderVocabFile(context, profile)
            check(vocabFile.isFile) { "Knowledge embedding vocab.txt is not installed." }
            return WordPieceTokenizer.fromVocabFile(vocabFile, profile.knowledgeMaxTokens)
                .also { wordPieceTokenizer = it }
        }
    }

    private fun getOrCreateHfTokenizer(context: Context, profile: SemanticModelProfile): HuggingFaceTokenizer {
        if (activeProfile == profile) {
            hfTokenizer?.let { return it }
        }
        synchronized(lock) {
            if (activeProfile == profile) {
                hfTokenizer?.let { return it }
            }
            val tokFile = SemanticModelManager.getTextEmbedderVocabFile(context, profile)
            check(tokFile.isFile) { "Knowledge embedding tokenizer.json is not installed." }
            return HuggingFaceTokenizer.fromFile(tokFile).also { hfTokenizer = it }
        }
    }

    fun embedQuery(
        context: Context,
        query: String,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): FloatArray? {
        val normalized = query.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty() || !SemanticModelManager.isKnowledgeModelInstalled(context, profile)) return null
        val cacheKey = "${profile.id}:$normalized"
        queryCache.get(cacheKey)?.let { return it }
        val prefixed = if (profile.knowledgeQueryPrefix.isNotEmpty()) {
            "${profile.knowledgeQueryPrefix}${query.trim()}"
        } else {
            normalized
        }
        val vec = embedRaw(context, prefixed, profile) ?: return null
        queryCache.put(cacheKey, vec)
        return vec
    }

    fun embedText(
        context: Context,
        text: String,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): FloatArray? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !SemanticModelManager.isKnowledgeModelInstalled(context, profile)) return null
        val prefixed = if (profile.knowledgePassagePrefix.isNotEmpty()) {
            "${profile.knowledgePassagePrefix}$trimmed"
        } else {
            trimmed
        }
        return embedRaw(context, prefixed, profile)
    }

    private fun embedRaw(context: Context, text: String, profile: SemanticModelProfile): FloatArray? {
        val ortSession = getOrCreateSession(context, profile)
        val inputIds: LongArray
        val attentionMask: LongArray
        val tokenTypeIds: LongArray?

        when (profile.knowledgeTokenizerType) {
            SemanticTokenizerType.WORDPIECE -> {
                val encoded = getOrCreateWordPieceTokenizer(context, profile).tokenize(text)
                inputIds = encoded.inputIds
                attentionMask = encoded.attentionMask
                tokenTypeIds = encoded.tokenTypeIds
            }
            SemanticTokenizerType.HUGGINGFACE_JSON -> {
                val encoded = getOrCreateHfTokenizer(context, profile).tokenizeXlmRoberta(text, profile.knowledgeMaxTokens)
                inputIds = encoded.inputIds
                attentionMask = encoded.attentionMask
                tokenTypeIds = null
            }
            SemanticTokenizerType.CLIP_BPE -> error("Unsupported knowledge tokenizer type")
        }

        val seqLen = inputIds.size.toLong()
        val env = OrtEnvironment.getEnvironment()

        val inputIdsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inputIds), longArrayOf(1L, seqLen))
        val attentionMaskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attentionMask), longArrayOf(1L, seqLen))
        val tokenTypeIdsTensor = if ("token_type_ids" in ortSession.inputNames) {
            val typeArr = tokenTypeIds ?: LongArray(inputIds.size) { 0L }
            OnnxTensor.createTensor(env, LongBuffer.wrap(typeArr), longArrayOf(1L, seqLen))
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
                val pooled = meanPool(raw, attentionMask, profile.knowledgeEmbeddingDim)
                SemanticVectorMath.l2Normalize(pooled)
            }
        } finally {
            inputIdsTensor.close()
            attentionMaskTensor.close()
            tokenTypeIdsTensor?.close()
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun meanPool(
        outputValue: Any?,
        attentionMask: LongArray,
        fallbackDim: Int = SemanticSearchConstants.KNOWLEDGE_EMBEDDING_DIM
    ): FloatArray {
        val batch = outputValue as? Array<*> ?: error("Unexpected text embedder output tensor type: ${outputValue?.javaClass?.name}")
        val seq = batch.firstOrNull() as? Array<FloatArray>
            ?: error("Unexpected text embedder 3D sequence shape")
        if (seq.isEmpty()) return FloatArray(fallbackDim)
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
            wordPieceTokenizer = null
            hfTokenizer = null
            activeProfile = null
            queryCache.evictAll()
        }
    }
}
