package com.amresalehin.emregallery.ai.embeddings

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.LongBuffer
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.math.exp
import com.amresalehin.emregallery.ai.constellation.*

/**
 * AnythingLLM-style on-device Cross-Encoder Reranker (`Xenova/ms-marco-MiniLM-L-6-v2` INT8 ONNX,
 * ~23 MB) powered by ONNX Runtime.
 *
 * When installed and a workspace's `vectorSearchMode == "rerank"`, scores `(query, chunkText)`
 * pairs jointly through the cross-encoder and applies sigmoid normalization `1 / (1 + exp(-logit))`.
 * When not downloaded yet, falls back transparently to a fast multi-signal lexical-proximity
 * reranker so `"rerank"` mode improves precision out of the box.
 */
object OnDeviceReranker {

    const val MODEL_NAME = "ms-marco-MiniLM-L-6-v2"
    const val APPROX_SIZE_LABEL = "~23 MB"
    private const val MODEL_SUBDIR = "semantic_models/reranker"
    private const val MODEL_FILENAME = "model_quantized.onnx"
    private const val VOCAB_FILENAME = "vocab.txt"
    private const val MAX_SEQ_LEN = 384

    private const val MODEL_URL =
        "https://huggingface.co/Xenova/ms-marco-MiniLM-L-6-v2/resolve/main/onnx/model_quantized.onnx"
    private const val VOCAB_URL =
        "https://huggingface.co/Xenova/ms-marco-MiniLM-L-6-v2/resolve/main/vocab.txt"

    private val sessionLock = ReentrantReadWriteLock()
    private val tokenizerLock = Any()
    @Volatile private var session: OrtSession? = null
    @Volatile private var tokenizer: WordPieceTokenizer? = null

    private val TOKEN_SPLIT = Regex("[^\\p{L}\\p{Nd}_]+")

    fun getModelDir(context: Context): File = File(context.applicationContext.filesDir, MODEL_SUBDIR)

    fun modelFile(context: Context): File = File(getModelDir(context), MODEL_FILENAME)

    fun vocabFile(context: Context): File = File(getModelDir(context), VOCAB_FILENAME)

    fun isInstalled(context: Context): Boolean {
        val m = modelFile(context)
        val v = vocabFile(context)
        return m.isFile && m.length() > 1_000_000L && v.isFile && v.length() > 10_000L
    }

    suspend fun downloadModel(
        context: Context,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null
    ) = withContext(Dispatchers.IO) {
        val dir = getModelDir(context)
        if (!dir.exists() && !dir.mkdirs()) {
            error("Unable to create reranker directory.")
        }
        downloadFile(VOCAB_URL, vocabFile(context)) { _, _ -> }
        downloadFile(MODEL_URL, modelFile(context), onProgress)
    }

    fun deleteModel(context: Context): Boolean {
        close()
        val dir = getModelDir(context)
        return if (dir.exists()) dir.deleteRecursively() else true
    }

    /**
     * Scores each candidate passage against [query] in `[0f, 1f]`.
     * Uses the ONNX Cross-Encoder when installed, otherwise falls back to multi-signal
     * exact-phrase + ordered term proximity + coverage scoring.
     */
    fun scorePassages(
        context: Context,
        query: String,
        passages: List<String>
    ): FloatArray {
        if (passages.isEmpty()) return FloatArray(0)
        if (isInstalled(context)) {
            val neural = runCatching { scoreWithOnnx(context, query, passages) }.getOrNull()
            if (neural != null && neural.size == passages.size) {
                return neural
            }
        }
        return FloatArray(passages.size) { idx -> fallbackScore(query, passages[idx]) }
    }

    private fun scoreWithOnnx(
        context: Context,
        query: String,
        passages: List<String>
    ): FloatArray {
        val tok = getOrCreateTokenizer(context)
        val scores = FloatArray(passages.size)
        withSession(context) { ortSession ->
            val env = OrtEnvironment.getEnvironment()
            val inputNames = ortSession.inputNames
            for (i in passages.indices) {
                val encoded = tok.tokenizePair(query, passages[i])
                val shape = longArrayOf(1L, encoded.inputIds.size.toLong())
                val inputs = HashMap<String, OnnxTensor>(3)
                try {
                    inputs["input_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.inputIds), shape)
                    if ("attention_mask" in inputNames) {
                        inputs["attention_mask"] = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.attentionMask), shape)
                    }
                    if ("token_type_ids" in inputNames) {
                        inputs["token_type_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(encoded.tokenTypeIds), shape)
                    }
                    ortSession.run(inputs).use { result ->
                        val logit = extractScalarLogit(result[0].value)
                        scores[i] = sigmoid(logit)
                    }
                } finally {
                    inputs.values.forEach { runCatching { it.close() } }
                }
            }
        }
        return scores
    }

    private fun extractScalarLogit(outputValue: Any?): Float {
        return when (outputValue) {
            is Array<*> -> {
                val first = outputValue.firstOrNull()
                when (first) {
                    is FloatArray -> first.firstOrNull() ?: 0f
                    is DoubleArray -> first.firstOrNull()?.toFloat() ?: 0f
                    else -> 0f
                }
            }
            is FloatArray -> outputValue.firstOrNull() ?: 0f
            is Float -> outputValue
            else -> 0f
        }
    }

    private fun sigmoid(x: Float): Float {
        val clamped = x.coerceIn(-20f, 20f).toDouble()
        return (1.0 / (1.0 + exp(-clamped))).toFloat()
    }

    /**
     * Multi-signal lexical-proximity reranker fallback when the ONNX cross-encoder is not downloaded.
     * Rewards exact query phrase match, high query-term coverage, and tight term proximity.
     */
    internal fun fallbackScore(query: String, passage: String): Float {
        val cleanQuery = query.trim().lowercase(Locale.ROOT)
        val cleanPassage = passage.lowercase(Locale.ROOT)
        if (cleanQuery.isEmpty() || cleanPassage.isEmpty()) return 0f

        val terms = cleanQuery.split(TOKEN_SPLIT).filter { it.length >= 2 }.distinct()
        if (terms.isEmpty()) return 0f

        var matched = 0
        val positions = ArrayList<Int>(terms.size)
        for (term in terms) {
            val pos = cleanPassage.indexOf(term)
            if (pos >= 0) {
                matched++
                positions.add(pos)
            }
        }
        if (matched == 0) return 0f

        val coverage = matched.toFloat() / terms.size.toFloat()
        val phraseBonus = if (cleanQuery.length >= 4 && cleanPassage.contains(cleanQuery)) 0.25f else 0f

        // Proximity bonus: tighter span between first and last matched term scores higher
        val proximityBonus = if (positions.size >= 2) {
            positions.sort()
            val span = (positions.last() - positions.first()).coerceAtLeast(1)
            (1.0f / (1.0f + span / 240.0f)) * 0.20f
        } else {
            0f
        }

        return (coverage * 0.55f + phraseBonus + proximityBonus).coerceIn(0f, 1f)
    }

    private fun getOrCreateTokenizer(context: Context): WordPieceTokenizer {
        tokenizer?.let { return it }
        synchronized(tokenizerLock) {
            tokenizer?.let { return it }
            val vocab = vocabFile(context)
            check(vocab.isFile) { "Reranker vocab.txt is not installed." }
            val loaded = WordPieceTokenizer.fromVocabFile(vocab, maxLength = MAX_SEQ_LEN)
            tokenizer = loaded
            return loaded
        }
    }

    private inline fun <T> withSession(context: Context, block: (OrtSession) -> T): T {
        val readLock = sessionLock.readLock()
        readLock.lock()
        try {
            val current = session
            if (current != null) return block(current)
        } finally {
            readLock.unlock()
        }

        val writeLock = sessionLock.writeLock()
        writeLock.lock()
        try {
            if (session == null) {
                val file = modelFile(context)
                check(file.isFile) { "Reranker ONNX model is not installed." }
                val env = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                session = env.createSession(file.absolutePath, opts)
            }
            readLock.lock()
        } finally {
            writeLock.unlock()
        }
        try {
            return block(session!!)
        } finally {
            readLock.unlock()
        }
    }

    fun close() {
        val writeLock = sessionLock.writeLock()
        writeLock.lock()
        try {
            runCatching { session?.close() }
            session = null
        } finally {
            writeLock.unlock()
        }
        synchronized(tokenizerLock) {
            tokenizer = null
        }
    }

    private suspend fun downloadFile(
        urlStr: String,
        target: File,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)?
    ) {
        val temp = File(target.parentFile, "${target.name}.part")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "EmreGallery/1.0")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                error("Download failed (HTTP $code)")
            }
            val total = conn.contentLengthLong.coerceAtLeast(0L)
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(temp).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        onProgress?.invoke(downloaded, total)
                    }
                }
            }
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "Failed to finalize ${target.name}" }
        } finally {
            conn?.disconnect()
            if (temp.exists()) temp.delete()
        }
    }
}
