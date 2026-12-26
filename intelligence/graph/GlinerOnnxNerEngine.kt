package com.amresalehin.emregallery.intelligence.graph

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.amresalehin.emregallery.intelligence.semantic.HuggingFaceTokenizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.LongBuffer
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.math.exp
import kotlin.math.ln

data class GlinerEntity(
    val text: String,
    val kind: GraphNodeKind,
    val score: Float
)

/**
 * Optional on-device zero-shot Named Entity Recognition (NER) powered by quantized
 * GLiNER (`onnx-community/gliner_small-v2.1`) running on the app's bundled ONNX Runtime.
 *
 * When installed, [KnowledgeGraphExtractor] uses this engine during offline vault indexing
 * to extract typed Person, Location, Event, and Concept entities instead of relying solely
 * on capitalization regex heuristics. When not installed, all calls degrade cleanly to empty.
 */
object GlinerOnnxNerEngine {

    private const val MODEL_SUBDIR = "models/gliner_small_v2_1"
    private const val MODEL_FILENAME = "model_quantized.onnx"
    private const val TOKENIZER_FILENAME = "tokenizer.json"

    private const val MODEL_MIN_BYTES = 40_000_000L
    private const val TOKENIZER_MIN_BYTES = 200_000L

    private const val MODEL_URL =
        "https://huggingface.co/onnx-community/gliner_small-v2.1/resolve/main/onnx/model_quantized.onnx"
    private const val TOKENIZER_URL =
        "https://huggingface.co/onnx-community/gliner_small-v2.1/resolve/main/tokenizer.json"

    private const val MAX_SEQ_TOKENS = 384
    private const val MAX_WORDS = 240
    private const val MAX_SPAN_WIDTH = 6
    private const val DEFAULT_THRESHOLD = 0.55f

    private val TARGET_LABELS = listOf(
        "person" to GraphNodeKind.PERSON,
        "location" to GraphNodeKind.LOCATION,
        "event" to GraphNodeKind.EVENT,
        "concept" to GraphNodeKind.CONCEPT,
        "organization" to GraphNodeKind.CONCEPT
    )

    private val sessionLock = ReentrantReadWriteLock()
    private val tokenizerLock = Any()
    @Volatile private var session: OrtSession? = null
    @Volatile private var tokenizer: HuggingFaceTokenizer? = null

    fun getModelDir(context: Context): File =
        File(context.applicationContext.filesDir, MODEL_SUBDIR)

    fun getModelFile(context: Context): File =
        File(getModelDir(context), MODEL_FILENAME)

    fun getTokenizerFile(context: Context): File =
        File(getModelDir(context), TOKENIZER_FILENAME)

    fun isInstalled(context: Context): Boolean {
        val m = getModelFile(context)
        val t = getTokenizerFile(context)
        return m.isFile && m.length() >= MODEL_MIN_BYTES &&
            t.isFile && t.length() >= TOKENIZER_MIN_BYTES
    }

    fun deleteModel(context: Context): Boolean {
        close()
        return runCatching {
            val dir = getModelDir(context)
            if (dir.exists()) dir.deleteRecursively() else true
        }.getOrDefault(false)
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

    suspend fun downloadModel(
        context: Context,
        awaitIfResumed: suspend () -> Unit = {},
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = getModelDir(context)
            if (!dir.exists() && !dir.mkdirs()) {
                throw IOException("Could not create GLiNER model directory")
            }
            val artifacts = listOf(
                Triple(TOKENIZER_FILENAME, TOKENIZER_URL, TOKENIZER_MIN_BYTES),
                Triple(MODEL_FILENAME, MODEL_URL, MODEL_MIN_BYTES)
            )
            var completedBase = 0L
            val estimatedTotal = 165_000_000L
            for ((name, urlStr, minBytes) in artifacts) {
                currentCoroutineContext().ensureActive()
                awaitIfResumed()
                val target = File(dir, name)
                if (target.isFile && target.length() >= minBytes) {
                    completedBase += target.length()
                    onProgress(completedBase, maxOf(estimatedTotal, completedBase))
                    continue
                }
                val tmp = File(dir, "$name.part")
                if (tmp.exists()) tmp.delete()
                try {
                    downloadFile(urlStr, tmp, awaitIfResumed) { fileBytes, fileTotal ->
                        val total = if (fileTotal > 0L) maxOf(estimatedTotal, completedBase + fileTotal) else estimatedTotal
                        onProgress(completedBase + fileBytes, total)
                    }
                } catch (t: Throwable) {
                    runCatching { tmp.delete() }
                    throw t
                }
                val actualBytes = tmp.length()
                if (actualBytes < minBytes) {
                    tmp.delete()
                    throw IOException("Downloaded $name is incomplete ($actualBytes bytes)")
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    throw IOException("Failed to finalize $name")
                }
                completedBase += target.length()
            }
            onProgress(completedBase, completedBase)
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }

    private suspend fun downloadFile(
        urlStr: String,
        destination: File,
        awaitIfResumed: suspend () -> Unit,
        onProgress: (Long, Long) -> Unit
    ) {
        var currentUrl = urlStr
        var redirects = 0
        while (redirects < 5) {
            currentCoroutineContext().ensureActive()
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "EmreGallery/1.0")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val next = conn.getHeaderField("Location")
                        ?: throw IOException("Redirect without Location header")
                    currentUrl = URL(URL(currentUrl), next).toString()
                    redirects++
                    continue
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IOException("HTTP $code downloading GLiNER artifact")
                }
                val total = conn.contentLengthLong.coerceAtLeast(0L)
                var copied = 0L
                val buf = ByteArray(64 * 1024)
                BufferedInputStream(conn.inputStream).use { input ->
                    destination.outputStream().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            awaitIfResumed()
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            copied += n
                            onProgress(copied, total)
                        }
                    }
                }
                return
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("Too many redirects downloading GLiNER artifact")
    }

    /**
     * Runs zero-shot span NER on [text] if the GLiNER ONNX model is installed.
     * Safe to call from background indexing threads; returns empty list if not installed or on error.
     */
    fun extractEntities(
        context: Context,
        text: String,
        threshold: Float = DEFAULT_THRESHOLD,
        maxEntities: Int = 16
    ): List<GlinerEntity> {
        if (text.isBlank() || !isInstalled(context)) return emptyList()
        return runCatching {
            val words = splitWords(text).take(MAX_WORDS)
            if (words.size < 2) return emptyList()

            val tok = getOrCreateTokenizer(context)
            val env = OrtEnvironment.getEnvironment()

            // Build prompt + word tokens and track 1-based word indices for GLiNER words_mask
            val inputIdsList = ArrayList<Long>(MAX_SEQ_TOKENS)
            val wordsMaskList = ArrayList<Long>(MAX_SEQ_TOKENS)

            val promptText = buildString {
                for ((label, _) in TARGET_LABELS) {
                    append("<<ENT>> ")
                    append(label)
                    append(' ')
                }
                append("<<SEP>>")
            }
            val promptTok = tok.tokenizeXlmRoberta(promptText, maxLength = 64)
            // Keep BOS + prompt tokens (strip trailing EOS)
            val promptCount = (promptTok.inputIds.size - 1).coerceAtLeast(1)
            for (i in 0 until promptCount) {
                inputIdsList.add(promptTok.inputIds[i])
                wordsMaskList.add(0L)
            }

            var actualWordCount = 0
            for (wIdx in words.indices) {
                val wTok = tok.tokenizeXlmRoberta(words[wIdx], maxLength = 16)
                // Strip leading BOS and trailing EOS
                val innerStart = 1
                val innerEnd = (wTok.inputIds.size - 1).coerceAtLeast(innerStart)
                val pieceCount = (innerEnd - innerStart).coerceAtLeast(0)
                if (pieceCount == 0) continue
                if (inputIdsList.size + pieceCount >= MAX_SEQ_TOKENS - 1) break
                actualWordCount++
                for (p in innerStart until innerEnd) {
                    inputIdsList.add(wTok.inputIds[p])
                    wordsMaskList.add(if (p == innerStart) actualWordCount.toLong() else 0L)
                }
            }
            // Append EOS
            val eosId = promptTok.inputIds.lastOrNull() ?: 2L
            inputIdsList.add(eosId)
            wordsMaskList.add(0L)

            if (actualWordCount < 1) return emptyList()

            val seqLen = inputIdsList.size
            val inputIds = LongArray(seqLen) { inputIdsList[it] }
            val attentionMask = LongArray(seqLen) { 1L }
            val wordsMask = LongArray(seqLen) { wordsMaskList[it] }
            val textLengths = longArrayOf(actualWordCount.toLong())

            val numSpans = actualWordCount * MAX_SPAN_WIDTH
            val spanIdx = LongArray(numSpans * 2)
            val spanMask = BooleanArray(numSpans)
            var sPos = 0
            for (start in 0 until actualWordCount) {
                for (width in 0 until MAX_SPAN_WIDTH) {
                    val end = start + width
                    if (end < actualWordCount) {
                        spanIdx[sPos * 2] = start.toLong()
                        spanIdx[sPos * 2 + 1] = end.toLong()
                        spanMask[sPos] = true
                    } else {
                        spanIdx[sPos * 2] = 0L
                        spanIdx[sPos * 2 + 1] = 0L
                        spanMask[sPos] = false
                    }
                    sPos++
                }
            }

            withSession(context) { ortSession ->
                val expectedInputs = ortSession.inputNames
                val inputs = HashMap<String, OnnxTensor>(6)
                try {
                    if ("input_ids" in expectedInputs) {
                        inputs["input_ids"] = OnnxTensor.createTensor(
                            env, LongBuffer.wrap(inputIds), longArrayOf(1L, seqLen.toLong())
                        )
                    }
                    if ("attention_mask" in expectedInputs) {
                        inputs["attention_mask"] = OnnxTensor.createTensor(
                            env, LongBuffer.wrap(attentionMask), longArrayOf(1L, seqLen.toLong())
                        )
                    }
                    if ("words_mask" in expectedInputs) {
                        inputs["words_mask"] = OnnxTensor.createTensor(
                            env, LongBuffer.wrap(wordsMask), longArrayOf(1L, seqLen.toLong())
                        )
                    }
                    if ("text_lengths" in expectedInputs) {
                        inputs["text_lengths"] = OnnxTensor.createTensor(
                            env, LongBuffer.wrap(textLengths), longArrayOf(1L, 1L)
                        )
                    }
                    if ("span_idx" in expectedInputs) {
                        inputs["span_idx"] = OnnxTensor.createTensor(
                            env, LongBuffer.wrap(spanIdx), longArrayOf(1L, numSpans.toLong(), 2L)
                        )
                    }
                    if ("span_mask" in expectedInputs) {
                        inputs["span_mask"] = OnnxTensor.createTensor(
                            env, arrayOf(spanMask)
                        )
                    }

                    ortSession.run(inputs).use { result ->
                        val rawOut = result[0].value
                        decodeLogits(
                            rawOutput = rawOut,
                            words = words,
                            wordCount = actualWordCount,
                            threshold = threshold,
                            maxEntities = maxEntities
                        )
                    }
                } finally {
                    for (tensor in inputs.values) {
                        runCatching { tensor.close() }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeLogits(
        rawOutput: Any?,
        words: List<String>,
        wordCount: Int,
        threshold: Float,
        maxEntities: Int
    ): List<GlinerEntity> {
        val candidates = ArrayList<Triple<IntRange, GraphNodeKind, Float>>()
        val clampedThreshold = threshold.coerceIn(0.001f, 0.999f)
        // Exact monotonic logit cutoff avoids 98%+ of exp() calls while preserving identical scores
        val logitThreshold = ln((clampedThreshold / (1f - clampedThreshold)).toDouble()).toFloat()

        // Shape [1, wordCount, MAX_SPAN_WIDTH, numLabels]
        val arr4d = rawOutput as? Array<Array<Array<FloatArray>>>
        if (arr4d != null && arr4d.isNotEmpty()) {
            val batch = arr4d[0]
            val limitW = minOf(batch.size, wordCount)
            for (start in 0 until limitW) {
                val widths = batch[start]
                val limitSpan = minOf(widths.size, MAX_SPAN_WIDTH)
                for (w in 0 until limitSpan) {
                    val end = start + w
                    if (end >= wordCount) continue
                    val labelLogits = widths[w]
                    var bestIdx = -1
                    var bestLogit = logitThreshold
                    val limitL = minOf(labelLogits.size, TARGET_LABELS.size)
                    for (l in 0 until limitL) {
                        val logit = labelLogits[l]
                        if (logit >= bestLogit) {
                            bestLogit = logit
                            bestIdx = l
                        }
                    }
                    if (bestIdx >= 0) {
                        val prob = sigmoid(bestLogit)
                        if (prob >= threshold) {
                            candidates.add(Triple(start..end, TARGET_LABELS[bestIdx].second, prob))
                        }
                    }
                }
            }
        } else {
            // Shape [1, numSpans, numLabels]
            val arr3d = rawOutput as? Array<Array<FloatArray>>
            if (arr3d != null && arr3d.isNotEmpty()) {
                val batch = arr3d[0]
                for (s in batch.indices) {
                    val start = s / MAX_SPAN_WIDTH
                    val end = start + (s % MAX_SPAN_WIDTH)
                    if (start >= wordCount || end >= wordCount) continue
                    val labelLogits = batch[s]
                    var bestIdx = -1
                    var bestLogit = logitThreshold
                    val limitL = minOf(labelLogits.size, TARGET_LABELS.size)
                    for (l in 0 until limitL) {
                        val logit = labelLogits[l]
                        if (logit >= bestLogit) {
                            bestLogit = logit
                            bestIdx = l
                        }
                    }
                    if (bestIdx >= 0) {
                        val prob = sigmoid(bestLogit)
                        if (prob >= threshold) {
                            candidates.add(Triple(start..end, TARGET_LABELS[bestIdx].second, prob))
                        }
                    }
                }
            }
        }

        if (candidates.isEmpty()) return emptyList()
        candidates.sortByDescending { it.third }

        val usedWords = BooleanArray(wordCount)
        val seenKeys = HashSet<String>(minOf(candidates.size, maxEntities) * 2)
        val out = ArrayList<GlinerEntity>(minOf(candidates.size, maxEntities))

        for ((range, kind, score) in candidates) {
            if (out.size >= maxEntities) break
            var overlaps = false
            for (idx in range.first..range.last) {
                if (usedWords[idx]) {
                    overlaps = true
                    break
                }
            }
            if (overlaps) continue
            val spanText = words.subList(range.first, range.last + 1)
                .joinToString(" ")
                .trim(' ', '.', ',', ':', ';', '(', ')', '[', ']', '"', '\'')
            if (spanText.length !in 2..48) continue
            val normKey = "${kind.wire}:${spanText.lowercase(Locale.ROOT)}"
            if (!seenKeys.add(normKey)) continue
            for (idx in range.first..range.last) usedWords[idx] = true
            out.add(GlinerEntity(text = spanText, kind = kind, score = score))
        }
        return out
    }

    private fun sigmoid(x: Float): Float {
        if (!x.isFinite()) return 0f
        return (1.0 / (1.0 + exp(-x.coerceIn(-20f, 20f).toDouble()))).toFloat()
    }

    private val WHITESPACE_SPLIT_REGEX = Regex("\\s+")

    private fun splitWords(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        return WHITESPACE_SPLIT_REGEX.split(trimmed).filter { it.isNotEmpty() }
    }

    private fun getOrCreateTokenizer(context: Context): HuggingFaceTokenizer {
        tokenizer?.let { return it }
        synchronized(tokenizerLock) {
            tokenizer?.let { return it }
            val tokFile = getTokenizerFile(context)
            check(tokFile.isFile) { "GLiNER tokenizer.json is not installed." }
            return HuggingFaceTokenizer.fromFile(tokFile).also { tokenizer = it }
        }
    }

    private inline fun <T> withSession(
        context: Context,
        block: (OrtSession) -> T
    ): T {
        val readLock = sessionLock.readLock()
        val writeLock = sessionLock.writeLock()
        readLock.lock()
        var current = session
        if (current == null) {
            readLock.unlock()
            writeLock.lock()
            try {
                current = session
                if (current == null) {
                    val file = getModelFile(context)
                    check(file.isFile) { "GLiNER ONNX model is not installed." }
                    val env = OrtEnvironment.getEnvironment()
                    val opts = OrtSession.SessionOptions().apply {
                        setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
                        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    }
                    current = try {
                        env.createSession(file.absolutePath, opts).also { session = it }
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
            block(checkNotNull(current))
        } finally {
            readLock.unlock()
        }
    }
}
