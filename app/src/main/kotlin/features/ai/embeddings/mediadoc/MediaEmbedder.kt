package com.amresalehin.emre.ai.embeddings

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.LruCache
import java.nio.LongBuffer
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import com.amresalehin.emre.ai.gallery3d.*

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
                        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                        setIntraOpNumThreads(threads)
                        setInterOpNumThreads(1)
                        setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                        runCatching { setMemoryPatternOptimization(true) }
                        // Disable unbounded CPU arena so ONNX releases temporary native buffers
                        // instead of hoarding peak-spike RAM across long background indexing runs.
                        runCatching { setCPUArenaAllocator(false) }
                        runCatching { addConfigEntry("session.intra_op.allow_spinning", "0") }
                        // Keep standard ORT CPU/NEON EP (avoid XNNPACK native crashes on dynamic [batch, seqLen] shapes).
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

    /**
     * Batched ONNX dense text embedding for multi-chunk documents.
     * Tokenizes up to [batchSize] chunks together, pads to the batch's max token length,
     * and runs a single `[batchSize, seqLen]` ONNX Runtime inference pass.
     * Falls back automatically to sequential [embedText] if a model rejects dynamic batching.
     */
    fun embedBatch(
        context: Context,
        texts: List<String>,
        profile: SemanticModelProfile = SemanticIndexingSettings.getSelectedProfile(context),
        batchSize: Int = 8,
        beforeEachBatch: (() -> Unit)? = null
    ): List<FloatArray?> {
        if (texts.isEmpty()) return emptyList()
        if (!SemanticModelManager.isKnowledgeModelInstalled(context, profile)) {
            return List(texts.size) { null }
        }
        // Cap batch size by model hidden dimension to prevent native attention-matrix OOM/LMK kills
        // (e.g., 768-dim 512-token E5-base needs ~4x more activation RAM than 384-dim MiniLM).
        val modelSafeMaxBatch = if (profile.knowledgeEmbeddingDim >= 512 || profile.knowledgeMaxTokens >= 512) 2 else 4
        val effectiveBatchSize = batchSize.coerceIn(1, modelSafeMaxBatch)
        if (texts.size == 1 || effectiveBatchSize == 1) {
            return texts.map {
                beforeEachBatch?.invoke()
                embedText(context, it, profile)
            }
        }

        // Length-bucket non-empty chunks so chunks in the same ONNX batch have similar token
        // lengths, cutting wasted padding compute and native tensor memory by 30-50%.
        val results = arrayOfNulls<FloatArray>(texts.size)
        val nonEmptyOrder = ArrayList<Pair<Int, String>>(texts.size)
        for (i in texts.indices) {
            val trimmed = texts[i].trim()
            if (trimmed.isNotEmpty()) {
                val prefixed = if (profile.knowledgePassagePrefix.isNotEmpty()) {
                    "${profile.knowledgePassagePrefix}$trimmed"
                } else {
                    trimmed
                }
                nonEmptyOrder.add(i to prefixed)
            }
        }
        if (nonEmptyOrder.size > effectiveBatchSize) {
            nonEmptyOrder.sortBy { it.second.length }
        }

        var offset = 0
        while (offset < nonEmptyOrder.size) {
            beforeEachBatch?.invoke()
            // Dynamically bound batch size so longest-chunk padding never exceeds ~1024 total tokens
            var takeCount = 1
            while (takeCount < effectiveBatchSize && offset + takeCount < nonEmptyOrder.size) {
                val estMaxTokens = (nonEmptyOrder[offset + takeCount].second.length / 3).coerceIn(32, profile.knowledgeMaxTokens)
                if ((takeCount + 1) * estMaxTokens > 1024) break
                takeCount++
            }
            val end = offset + takeCount
            val slice = nonEmptyOrder.subList(offset, end)
            if (slice.size == 1) {
                results[slice[0].first] = runCatching { embedRaw(context, slice[0].second, profile) }.getOrNull()
            } else {
                val sliceTexts = slice.map { it.second }
                val batchOut = try {
                    embedRawBatch(context, sliceTexts, profile)
                } catch (_: OutOfMemoryError) {
                    // Release native session immediately and fall back to batch=1 so the app never crashes
                    close()
                    null
                } catch (_: Throwable) {
                    null
                }
                if (batchOut != null && batchOut.size == slice.size) {
                    for (k in slice.indices) {
                        results[slice[k].first] = batchOut[k]
                    }
                } else {
                    for (k in slice.indices) {
                        beforeEachBatch?.invoke()
                        results[slice[k].first] = try {
                            embedRaw(context, slice[k].second, profile)
                        } catch (_: OutOfMemoryError) {
                            close()
                            null
                        } catch (_: Throwable) {
                            null
                        }
                    }
                }
            }
            offset = end
        }
        return results.toList()
    }

    private fun embedRawBatch(
        context: Context,
        texts: List<String>,
        profile: SemanticModelProfile
    ): List<FloatArray> {
        val batchCount = texts.size
        val encodedIds = ArrayList<LongArray>(batchCount)
        val encodedMasks = ArrayList<LongArray>(batchCount)
        val encodedTypes = ArrayList<LongArray?>(batchCount)
        var maxSeqLen = 0

        when (profile.knowledgeTokenizerType) {
            SemanticTokenizerType.WORDPIECE -> {
                val tok = getOrCreateWordPieceTokenizer(context, profile)
                for (t in texts) {
                    val enc = tok.tokenize(t)
                    encodedIds.add(enc.inputIds)
                    encodedMasks.add(enc.attentionMask)
                    encodedTypes.add(enc.tokenTypeIds)
                    if (enc.inputIds.size > maxSeqLen) maxSeqLen = enc.inputIds.size
                }
            }
            SemanticTokenizerType.HUGGINGFACE_JSON -> {
                val tok = getOrCreateHfTokenizer(context, profile)
                for (t in texts) {
                    val enc = tok.tokenizeXlmRoberta(t, profile.knowledgeMaxTokens)
                    encodedIds.add(enc.inputIds)
                    encodedMasks.add(enc.attentionMask)
                    encodedTypes.add(null)
                    if (enc.inputIds.size > maxSeqLen) maxSeqLen = enc.inputIds.size
                }
            }
            SemanticTokenizerType.CLIP_BPE -> error("Unsupported knowledge tokenizer type")
        }

        if (maxSeqLen <= 0) return List(batchCount) { FloatArray(profile.knowledgeEmbeddingDim) }
        val totalElems = batchCount * maxSeqLen
        val flatIds = LongArray(totalElems)
        val flatMasks = LongArray(totalElems)
        val flatTypes = LongArray(totalElems)
        for (b in 0 until batchCount) {
            val ids = encodedIds[b]
            val masks = encodedMasks[b]
            val types = encodedTypes[b]
            val base = b * maxSeqLen
            System.arraycopy(ids, 0, flatIds, base, ids.size)
            System.arraycopy(masks, 0, flatMasks, base, masks.size)
            if (types != null) {
                System.arraycopy(types, 0, flatTypes, base, minOf(types.size, maxSeqLen))
            }
        }

        val shape = longArrayOf(batchCount.toLong(), maxSeqLen.toLong())
        val env = OrtEnvironment.getEnvironment()
        return withSession(context, profile) { ortSession ->
            var inputIdsTensor: OnnxTensor? = null
            var attentionMaskTensor: OnnxTensor? = null
            var tokenTypeIdsTensor: OnnxTensor? = null
            try {
                inputIdsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(flatIds), shape)
                attentionMaskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(flatMasks), shape)
                if ("token_type_ids" in ortSession.inputNames) {
                    tokenTypeIdsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(flatTypes), shape)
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
                    val ortVal = results.get(outName).get()
                    val pooled = (ortVal as? OnnxTensor)?.let { tensor ->
                        meanPoolBatchFromTensor(tensor, encodedMasks, profile.knowledgeEmbeddingDim)
                    } ?: meanPoolBatch(ortVal.value, encodedMasks, profile.knowledgeEmbeddingDim)
                    pooled.map { SemanticVectorMath.l2Normalize(it) }
                }
            } finally {
                runCatching { inputIdsTensor?.close() }
                runCatching { attentionMaskTensor?.close() }
                runCatching { tokenTypeIdsTensor?.close() }
            }
        }
    }

    /**
     * Zero-3D-allocation mean pooling directly over [OnnxTensor.getFloatBuffer], avoiding JNI
     * allocation of thousands of nested `FloatArray` objects per batch on Android.
     */
    internal fun meanPoolBatchFromTensor(
        tensor: OnnxTensor,
        attentionMasks: List<LongArray>,
        fallbackDim: Int = SemanticSearchConstants.KNOWLEDGE_EMBEDDING_DIM
    ): List<FloatArray>? {
        val fb = runCatching { tensor.floatBuffer }.getOrNull() ?: return null
        val shape = tensor.info?.shape ?: return null
        return meanPoolFromFlatFloats(fb, shape, attentionMasks, fallbackDim)
    }

    internal fun meanPoolFromFlatFloats(
        fb: java.nio.FloatBuffer,
        shape: LongArray,
        attentionMasks: List<LongArray>,
        fallbackDim: Int = SemanticSearchConstants.KNOWLEDGE_EMBEDDING_DIM
    ): List<FloatArray>? {
        val batchCount = attentionMasks.size
        if (batchCount == 0) return emptyList()
        return when (shape.size) {
            2 -> {
                val bDim = shape[0].toInt()
                val dim = shape[1].toInt()
                if (bDim < batchCount || dim <= 0) return null
                val out = ArrayList<FloatArray>(batchCount)
                for (b in 0 until batchCount) {
                    val vec = FloatArray(dim)
                    val base = b * dim
                    for (d in 0 until dim) {
                        vec[d] = fb.get(base + d)
                    }
                    out.add(vec)
                }
                out
            }
            3 -> {
                val bDim = shape[0].toInt()
                val seqLen = shape[1].toInt()
                val dim = shape[2].toInt()
                if (bDim < batchCount || dim <= 0) return null
                val out = ArrayList<FloatArray>(batchCount)
                for (b in 0 until batchCount) {
                    if (seqLen <= 0) {
                        out.add(FloatArray(fallbackDim))
                        continue
                    }
                    val mask = attentionMasks[b]
                    val sum = FloatArray(dim)
                    var count = 0f
                    val limit = minOf(seqLen, mask.size)
                    val batchOffset = b * seqLen * dim
                    for (t in 0 until limit) {
                        if (mask[t] != 0L) {
                            val tokenOffset = batchOffset + t * dim
                            for (d in 0 until dim) {
                                sum[d] += fb.get(tokenOffset + d)
                            }
                            count += 1f
                        }
                    }
                    val denom = count.coerceAtLeast(1f)
                    for (d in 0 until dim) {
                        sum[d] /= denom
                    }
                    out.add(sum)
                }
                out
            }
            else -> null
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun meanPoolBatch(
        outputValue: Any?,
        attentionMasks: List<LongArray>,
        fallbackDim: Int = SemanticSearchConstants.KNOWLEDGE_EMBEDDING_DIM
    ): List<FloatArray> {
        val batch = outputValue as? Array<*>
            ?: error("Unexpected batched embedder output tensor type: ${outputValue?.javaClass?.name}")
        val out = ArrayList<FloatArray>(attentionMasks.size)
        for (b in attentionMasks.indices) {
            val row = batch.getOrNull(b)
            if (row is FloatArray) {
                out.add(row.copyOf())
                continue
            }
            val seq = (row as? Array<*>)?.takeIf { arr -> arr.all { it is FloatArray } } as? Array<FloatArray>
                ?: error("Unexpected batched embedder 3D sequence shape: ${row?.javaClass?.name}")
            if (seq.isEmpty()) {
                out.add(FloatArray(fallbackDim))
                continue
            }
            val mask = attentionMasks[b]
            val dim = seq[0].size
            val sum = FloatArray(dim)
            var count = 0f
            val limit = minOf(seq.size, mask.size)
            for (t in 0 until limit) {
                if (mask[t] != 0L) {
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
            out.add(sum)
        }
        return out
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
                    val ortVal = results.get(outName).get()
                    val pooled = (ortVal as? OnnxTensor)?.let { tensor ->
                        meanPoolBatchFromTensor(tensor, listOf(attentionMask), profile.knowledgeEmbeddingDim)?.firstOrNull()
                    } ?: meanPool(ortVal.value, attentionMask, profile.knowledgeEmbeddingDim)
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
