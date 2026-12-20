package com.amresalehin.emregallery.semantic

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.LruCache
import java.nio.LongBuffer
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * On-device dense text embedding engine powered by ONNX Runtime.
 * Supports both:
 * - [SemanticModelProfile.FAST]: `Xenova/all-MiniLM-L6-v2` (384-dim, 256 tokens, WordPiece)
 * - [SemanticModelProfile.ACCURATE_MULTILINGUAL]: `Xenova/multilingual-e5-base` (768-dim, 512 tokens,
 *   100+ languages, SentencePiece Unigram with `query: ` / `passage: ` asymmetric prefixes)
 *
 * All native [OrtSession] runs are guarded by a [ReentrantReadWriteLock] so concurrent
 * [close] or profile switches never cause use-after-close native crashes.
 */
object MediaKnowledgeEmbedder {

    private val sessionLock = ReentrantReadWriteLock()
    private val tokenizerLock = Any()
    @Volatile private var activeProfile: SemanticModelProfile? = null
    @Volatile private var activeTokenizerProfile: SemanticModelProfile? = null
    @Volatile private var session: OrtSession? = null
    @Volatile private var wordPieceTokenizer: WordPieceTokenizer? = null
    @Volatile private var hfTokenizer: HuggingFaceTokenizer? = null
    private val queryCache = object : LruCache<String, FloatArray>(32) {}

    private inline fun <T> withSession(
        context: Context,
        profile: SemanticModelProfile,
        block: (OrtSession) -> T
    ): T {
        val readLock = sessionLock.readLock()
        val writeLock = sessionLock.writeLock()

        readLock.lock()
        var ortSession = if (activeProfile == profile) session else null
        if (ortSession == null) {
            readLock.unlock()
            writeLock.lock()
            try {
                if (activeProfile == profile && session != null) {
                    ortSession = session
                } else {
                    runCatching { session?.close() }
                    session = null
                    activeProfile = null
                    val modelFile = SemanticModelManager.getTextEmbedderModelFile(context, profile)
                    check(modelFile.isFile) { "Knowledge embedding model (${profile.knowledgeModelId}) is not installed." }
                    val env = OrtEnvironment.getEnvironment()
                    val opts = OrtSession.SessionOptions().apply {
                        setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
                        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    }
                    ortSession = try {
                        env.createSession(modelFile.absolutePath, opts).also {
                            session = it
                            activeProfile = profile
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
            block(checkNotNull(ortSession))
        } finally {
            readLock.unlock()
        }
    }

    private fun getOrCreateWordPieceTokenizer(context: Context, profile: SemanticModelProfile): WordPieceTokenizer {
        if (activeTokenizerProfile == profile) {
            wordPieceTokenizer?.let { return it }
        }
        synchronized(tokenizerLock) {
            if (activeTokenizerProfile == profile) {
                wordPieceTokenizer?.let { return it }
            }
            val vocabFile = SemanticModelManager.getTextEmbedderVocabFile(context, profile)
            check(vocabFile.isFile) { "Knowledge embedding vocab.txt is not installed." }
            val loaded = WordPieceTokenizer.fromVocabFile(vocabFile, profile.knowledgeMaxTokens)
            hfTokenizer = null
            wordPieceTokenizer = loaded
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
            val tokFile = SemanticModelManager.getTextEmbedderVocabFile(context, profile)
            check(tokFile.isFile) { "Knowledge embedding tokenizer.json is not installed." }
            val loaded = HuggingFaceTokenizer.fromFile(tokFile)
            wordPieceTokenizer = null
            hfTokenizer = loaded
            activeTokenizerProfile = profile
            return loaded
        }
    }

    fun embedQuery(
        context: Context,
        query: String,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context)
    ): FloatArray? {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || !SemanticModelManager.isKnowledgeModelInstalled(context, profile)) return null
        val normalized = trimmed.lowercase(Locale.ROOT)
        val effectiveText = if (profile.knowledgeQueryPrefix.isNotEmpty()) trimmed else normalized
        val cacheKey = "${profile.id}:$effectiveText"
        queryCache.get(cacheKey)?.let { return it.copyOf() }
        val prefixed = if (profile.knowledgeQueryPrefix.isNotEmpty()) {
            "${profile.knowledgeQueryPrefix}$trimmed"
        } else {
            normalized
        }
        val vec = embedRaw(context, prefixed, profile) ?: return null
        queryCache.put(cacheKey, vec.copyOf())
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

        return withSession(context, profile) { ortSession ->
            var inputIdsTensor: OnnxTensor? = null
            var attentionMaskTensor: OnnxTensor? = null
            var tokenTypeIdsTensor: OnnxTensor? = null

            try {
                inputIdsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inputIds), longArrayOf(1L, seqLen))
                attentionMaskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attentionMask), longArrayOf(1L, seqLen))
                if ("token_type_ids" in ortSession.inputNames) {
                    val typeArr = tokenTypeIds ?: LongArray(inputIds.size) { 0L }
                    tokenTypeIdsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(typeArr), longArrayOf(1L, seqLen))
                }

                val inputs = HashMap<String, OnnxTensor>(3)
                inputs["input_ids"] = inputIdsTensor
                if ("attention_mask" in ortSession.inputNames) {
                    inputs["attention_mask"] = attentionMaskTensor
                }
                tokenTypeIdsTensor?.let { inputs["token_type_ids"] = it }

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
                runCatching { inputIdsTensor?.close() }
                runCatching { attentionMaskTensor?.close() }
                runCatching { tokenTypeIdsTensor?.close() }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun meanPool(
        outputValue: Any?,
        attentionMask: LongArray,
        fallbackDim: Int = SemanticSearchConstants.KNOWLEDGE_EMBEDDING_DIM
    ): FloatArray {
        if (outputValue is FloatArray) return outputValue.copyOf()
        val batch = outputValue as? Array<*> ?: error("Unexpected text embedder output tensor type: ${outputValue?.javaClass?.name}")
        val first = batch.firstOrNull()
        if (first is FloatArray) return first.copyOf()
        val seq = (first as? Array<*>)?.takeIf { arr -> arr.all { it is FloatArray } } as? Array<FloatArray>
            ?: error("Unexpected text embedder 3D sequence shape: ${first?.javaClass?.name}")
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

    fun closeIfProfile(profile: SemanticModelProfile) {
        val writeLock = sessionLock.writeLock()
        writeLock.lock()
        try {
            if (activeProfile == profile) {
                runCatching { session?.close() }
                session = null
                activeProfile = null
                queryCache.evictAll()
            }
        } finally {
            writeLock.unlock()
        }
        synchronized(tokenizerLock) {
            if (activeTokenizerProfile == profile) {
                wordPieceTokenizer = null
                hfTokenizer = null
                activeTokenizerProfile = null
            }
        }
    }

    fun close() {
        val writeLock = sessionLock.writeLock()
        writeLock.lock()
        try {
            runCatching { session?.close() }
            session = null
            activeProfile = null
            queryCache.evictAll()
        } finally {
            writeLock.unlock()
        }
        synchronized(tokenizerLock) {
            wordPieceTokenizer = null
            hfTokenizer = null
            activeTokenizerProfile = null
        }
    }
}
