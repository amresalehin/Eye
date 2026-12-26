package com.amresalehin.emregallery.intelligence.speech

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin ONNX Runtime ASR engine for NVIDIA NeMo-derived mobile speech models:
 *
 * 1. **Nemotron 3.5 ASR Streaming 0.6B INT8** (`SpeechModelArchitecture.NEMOTRON_RNNT_ONNX`)
 *    - Cache-aware streaming FastConformer Transducer (`encoder.int8.onnx`, `decoder.int8.onnx`,
 *      `joiner.int8.onnx`, `tokens.txt`), 40 languages + auto-detect via `prompt_index`.
 * 2. **Indic-Transcribe Core INT8** (`SpeechModelArchitecture.CANARY_AED_ONNX`)
 *    - Bodhan AI / AI4Bharat Canary-1B-v2 derivative (`encoder.onnx`, `decoder.onnx`,
 *      `bodhan_vocab.json`), 25 Indian languages + English in native script.
 *
 * Uses the app's bundled `onnxruntime-android` without adding extra native libraries.
 */
object NemoOnnxAsrEngine {

    private const val SAMPLE_RATE = 16_000
    private const val N_FFT = 512
    private const val WIN_LENGTH = 400
    private const val HOP_LENGTH = 160
    private const val N_MELS = 128
    private const val PREEMPH = 0.97f
    private const val LOG_ZERO_GUARD = 5.9604645e-8f // 2^-24 (NeMo standard)

    private const val CANARY_CHUNK_SAMPLES = SAMPLE_RATE * 30
    private const val CANARY_MAX_NEW_TOKENS = 256
    private const val RNNT_MAX_SYMBOLS_PER_STEP = 10

    private val sessionLock = Any()

    // Cached Nemotron RNN-T sessions
    @Volatile private var loadedNemotronTierId: String? = null
    @Volatile private var nemoEncoder: OrtSession? = null
    @Volatile private var nemoDecoder: OrtSession? = null
    @Volatile private var nemoJoiner: OrtSession? = null
    @Volatile private var nemoTokens: Array<String>? = null
    @Volatile private var nemoBlankId: Int = 0

    // Cached Canary AED sessions (Indic-Transcribe Core)
    @Volatile private var loadedCanaryTierId: String? = null
    @Volatile private var canaryEncoder: OrtSession? = null
    @Volatile private var canaryDecoder: OrtSession? = null
    @Volatile private var canaryVocab: CanaryVocab? = null

    private data class CanaryVocab(
        val idToToken: Array<String>,
        val tokenToId: Map<String, Int>,
        val eosId: Int
    )

    fun close() {
        synchronized(sessionLock) {
            runCatching { nemoEncoder?.close() }
            runCatching { nemoDecoder?.close() }
            runCatching { nemoJoiner?.close() }
            nemoEncoder = null
            nemoDecoder = null
            nemoJoiner = null
            nemoTokens = null
            loadedNemotronTierId = null

            runCatching { canaryEncoder?.close() }
            runCatching { canaryDecoder?.close() }
            canaryEncoder = null
            canaryDecoder = null
            canaryVocab = null
            loadedCanaryTierId = null
        }
    }

    // -------------------------------------------------------------------------
    // 1. Nemotron 3.5 ASR Streaming 0.6B INT8 (FastConformer RNN-T)
    // -------------------------------------------------------------------------

    fun transcribeNemotron(
        context: Context,
        pcm16k: FloatArray,
        language: SpeechLanguage,
        tier: WhisperModelTier,
        includeTimestamps: Boolean = false,
        baseOffsetSeconds: Int = 0
    ): String {
        if (pcm16k.isEmpty()) return ""
        return synchronized(sessionLock) {
            val loaded = ensureNemotronLoadedLocked(context, tier) ?: return@synchronized ""
            val (enc, dec, joiner, tokens) = loaded
            val blankId = nemoBlankId
            val env = OrtEnvironment.getEnvironment()

            val customMeta = runCatching { enc.metadata.customMetadata }.getOrDefault(emptyMap())
            val windowFrames = customMeta["window_size"]?.toIntOrNull()?.coerceIn(16, 256)
                ?: customMeta["chunk_size"]?.toIntOrNull()?.coerceIn(16, 256)
                ?: 65
            val shiftFrames = customMeta["chunk_shift"]?.toIntOrNull()?.coerceIn(16, windowFrames)
                ?: min(56, windowFrames)
            val normalizePerFeature = customMeta["normalize_type"]?.equals("per_feature", ignoreCase = true) == true
            val promptIndex = resolveNemotronPromptIndex(language, customMeta)

            // Compute 128-bin NeMo log-mel spectrogram: [N_MELS, totalFrames]
            val mel = computeNemoLogMel(pcm16k, normalizePerFeature = normalizePerFeature)
            val totalFrames = mel.size / N_MELS
            if (totalFrames <= 0) return@synchronized ""

            // Inspect encoder input tensor names & cache shapes dynamically
            val encInputsInfo = enc.inputInfo
            val signalInputName = encInputsInfo.keys.firstOrNull {
                it.contains("signal", ignoreCase = true) && !it.contains("len", ignoreCase = true)
            } ?: encInputsInfo.keys.firstOrNull { it == "x" || it == "audio" } ?: encInputsInfo.keys.first()
            val lengthInputName = encInputsInfo.keys.firstOrNull {
                (it.contains("signal", ignoreCase = true) && it.contains("len", ignoreCase = true)) ||
                    it.equals("length", ignoreCase = true) ||
                    it.equals("x_lens", ignoreCase = true)
            }
            val cacheChannelName = encInputsInfo.keys.firstOrNull { it.contains("cache_last_channel", ignoreCase = true) && !it.contains("len", ignoreCase = true) }
            val cacheTimeName = encInputsInfo.keys.firstOrNull { it.contains("cache_last_time", ignoreCase = true) }
            val cacheLenName = encInputsInfo.keys.firstOrNull { it.contains("cache_last_channel_len", ignoreCase = true) }
            val promptIndexName = encInputsInfo.keys.firstOrNull { it.contains("prompt", ignoreCase = true) }

            val signalShape = (encInputsInfo[signalInputName]?.info as? TensorInfo)?.shape
            val signalIsChannelFirst = signalShape == null || signalShape.size < 3 || signalShape[1] == N_MELS.toLong()

            val metaCh1 = customMeta["cache_last_channel_dim1"]?.toLongOrNull() ?: 24L
            val metaCh2 = customMeta["cache_last_channel_dim2"]?.toLongOrNull() ?: 56L
            val metaCh3 = customMeta["cache_last_channel_dim3"]?.toLongOrNull() ?: 1024L
            val metaTm1 = customMeta["cache_last_time_dim1"]?.toLongOrNull() ?: 24L
            val metaTm2 = customMeta["cache_last_time_dim2"]?.toLongOrNull() ?: 1024L
            val metaTm3 = customMeta["cache_last_time_dim3"]?.toLongOrNull() ?: 8L

            var chShape = (cacheChannelName?.let { encInputsInfo[it]?.info } as? TensorInfo)?.shape
                ?.mapIndexed { idx, d ->
                    if (d > 0L) d else when (idx) {
                        0 -> 1L
                        1 -> metaCh1
                        2 -> metaCh2
                        else -> metaCh3
                    }
                }
                ?.toLongArray()
                ?: longArrayOf(1L, metaCh1, metaCh2, metaCh3)
            var timeShape = (cacheTimeName?.let { encInputsInfo[it]?.info } as? TensorInfo)?.shape
                ?.mapIndexed { idx, d ->
                    if (d > 0L) d else when (idx) {
                        0 -> 1L
                        1 -> metaTm1
                        2 -> metaTm2
                        else -> metaTm3
                    }
                }
                ?.toLongArray()
                ?: longArrayOf(1L, metaTm1, metaTm2, metaTm3)

            var cacheChannelData = FloatArray(productOf(chShape))
            var cacheTimeData = FloatArray(productOf(timeShape))
            var cacheLenVal = 0L

            // Inspect decoder input names & LSTM state shapes
            val decInputsInfo = dec.inputInfo
            val decTargetName = decInputsInfo.keys.firstOrNull { it.contains("target", ignoreCase = true) && !it.contains("len", ignoreCase = true) }
                ?: decInputsInfo.keys.firstOrNull { it == "y" } ?: decInputsInfo.keys.first()
            val decTargetLenName = decInputsInfo.keys.firstOrNull { it.contains("target", ignoreCase = true) && it.contains("len", ignoreCase = true) }
            val decStateNames = decInputsInfo.keys.filter { it != decTargetName && it != decTargetLenName }
            val decTargetType = (decInputsInfo[decTargetName]?.info as? TensorInfo)?.type ?: OnnxJavaType.INT32

            val stateShapes = decStateNames.map { name ->
                (decInputsInfo[name]?.info as? TensorInfo)?.shape
                    ?.mapIndexed { idx, d -> if (d > 0L) d else when (idx) { 0 -> 2L; 1 -> 1L; else -> 640L } }
                    ?.toLongArray()
                    ?: longArrayOf(2L, 1L, 640L)
            }
            var decStates = stateShapes.map { FloatArray(productOf(it)) }

            // Inspect joiner input names
            val joinerInputs = joiner.inputInfo.keys.toList()
            val joinerEncName = joinerInputs.firstOrNull { it.contains("enc", ignoreCase = true) } ?: joinerInputs.first()
            val joinerDecName = joinerInputs.firstOrNull { it.contains("dec", ignoreCase = true) || it.contains("pred", ignoreCase = true) }
                ?: joinerInputs.last()
            val joinerEncShape = (joiner.inputInfo[joinerEncName]?.info as? TensorInfo)?.shape
            val joinerDecShape = (joiner.inputInfo[joinerDecName]?.info as? TensorInfo)?.shape

            // Initial decoder step with blank token
            var lastToken = blankId
            var decStep = runRnntDecoderStep(
                env = env,
                dec = dec,
                targetName = decTargetName,
                targetType = decTargetType,
                targetLenName = decTargetLenName,
                stateNames = decStateNames,
                stateShapes = stateShapes,
                states = decStates,
                tokenId = lastToken
            ) ?: return@synchronized ""
            var currentDecOut = decStep.first
            decStates = decStep.second

            val emittedIds = ArrayList<Int>(256)
            val timestampedSegments = ArrayList<Pair<Int, String>>()
            val segmentTokenIds = ArrayList<Int>(64)
            var currentSegmentStartSec = baseOffsetSeconds

            // Stream chunks through cache-aware FastConformer encoder (windowFrames with shiftFrames stride)
            var frameOffset = 0
            while (frameOffset < totalFrames) {
                val thisFrames = min(windowFrames, totalFrames - frameOffset)
                // Pad final short chunk to windowFrames for conv subsampling stability
                val feedFrames = max(thisFrames, min(windowFrames, 16))
                val signalBuf = FloatArray(N_MELS * feedFrames)
                if (signalIsChannelFirst) {
                    for (m in 0 until N_MELS) {
                        val srcRow = m * totalFrames + frameOffset
                        val dstRow = m * feedFrames
                        System.arraycopy(mel, srcRow, signalBuf, dstRow, thisFrames)
                    }
                } else {
                    for (t in 0 until thisFrames) {
                        val dstRow = t * N_MELS
                        for (m in 0 until N_MELS) {
                            signalBuf[dstRow + m] = mel[m * totalFrames + frameOffset + t]
                        }
                    }
                }
                val sigShape = if (signalIsChannelFirst) {
                    longArrayOf(1L, N_MELS.toLong(), feedFrames.toLong())
                } else {
                    longArrayOf(1L, feedFrames.toLong(), N_MELS.toLong())
                }

                val encInputs = LinkedHashMap<String, OnnxTensor>()
                try {
                    encInputs[signalInputName] = OnnxTensor.createTensor(env, FloatBuffer.wrap(signalBuf), sigShape)
                    if (lengthInputName != null) {
                        encInputs[lengthInputName] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(thisFrames.toLong())), longArrayOf(1L))
                    }
                    if (cacheChannelName != null) {
                        encInputs[cacheChannelName] = OnnxTensor.createTensor(env, FloatBuffer.wrap(cacheChannelData), chShape)
                    }
                    if (cacheTimeName != null) {
                        encInputs[cacheTimeName] = OnnxTensor.createTensor(env, FloatBuffer.wrap(cacheTimeData), timeShape)
                    }
                    if (cacheLenName != null) {
                        encInputs[cacheLenName] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(cacheLenVal)), longArrayOf(1L))
                    }
                    if (promptIndexName != null) {
                        val pInfo = encInputsInfo[promptIndexName]?.info as? TensorInfo
                        val pShape = if (pInfo?.shape?.isEmpty() == true) longArrayOf() else longArrayOf(1L)
                        encInputs[promptIndexName] = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(promptIndex)), pShape)
                    }

                    enc.run(encInputs).use { encResult ->
                        val encOutTensor = encResult[0] as OnnxTensor
                        val encOutShape = encOutTensor.info.shape // [1, D, T_enc] or [1, T_enc, D]
                        val encFlat = extractFloatArray(encOutTensor)
                        val validEncSteps = if (encResult.size() > 1) {
                            runCatching { extractLongScalar(encResult[1] as OnnxTensor).toInt() }.getOrDefault(-1)
                        } else -1

                        // Update streaming caches and their dynamic shapes from outputs 2, 3, 4 if present
                        if (encResult.size() > 2 && cacheChannelName != null) {
                            val nextChTensor = encResult[2] as OnnxTensor
                            val nextCh = extractFloatArray(nextChTensor)
                            if (nextCh.isNotEmpty()) {
                                cacheChannelData = nextCh
                                chShape = nextChTensor.info.shape
                            }
                        }
                        if (encResult.size() > 3 && cacheTimeName != null) {
                            val nextTimeTensor = encResult[3] as OnnxTensor
                            val nextTime = extractFloatArray(nextTimeTensor)
                            if (nextTime.isNotEmpty()) {
                                cacheTimeData = nextTime
                                timeShape = nextTimeTensor.info.shape
                            }
                        }
                        if (encResult.size() > 4 && cacheLenName != null) {
                            cacheLenVal = runCatching { extractLongScalar(encResult[4] as OnnxTensor) }.getOrDefault(cacheLenVal)
                        }

                        val (encDim, encSteps, encChannelFirst) = resolveEncLayout(encOutShape)
                        val stepsToDecode = if (validEncSteps in 1..encSteps) validEncSteps else encSteps
                        val frameVec = FloatArray(encDim)

                        for (t in 0 until stepsToDecode) {
                            if (encChannelFirst) {
                                for (d in 0 until encDim) {
                                    frameVec[d] = encFlat[d * encSteps + t]
                                }
                            } else {
                                System.arraycopy(encFlat, t * encDim, frameVec, 0, encDim)
                            }

                            var symbolsThisStep = 0
                            while (symbolsThisStep < RNNT_MAX_SYMBOLS_PER_STEP) {
                                val nextToken = runRnntJoinerArgmax(
                                    env = env,
                                    joiner = joiner,
                                    encName = joinerEncName,
                                    decName = joinerDecName,
                                    encShapeHint = joinerEncShape,
                                    decShapeHint = joinerDecShape,
                                    encFrame = frameVec,
                                    decFrame = currentDecOut
                                )
                                if (nextToken < 0 || nextToken == blankId) break
                                emittedIds.add(nextToken)
                                segmentTokenIds.add(nextToken)
                                lastToken = nextToken
                                symbolsThisStep++

                                val updated = runRnntDecoderStep(
                                    env = env,
                                    dec = dec,
                                    targetName = decTargetName,
                                    targetType = decTargetType,
                                    targetLenName = decTargetLenName,
                                    stateNames = decStateNames,
                                    stateShapes = stateShapes,
                                    states = decStates,
                                    tokenId = lastToken
                                ) ?: break
                                currentDecOut = updated.first
                                decStates = updated.second
                            }
                        }
                    }
                } finally {
                    encInputs.values.forEach { runCatching { it.close() } }
                }

                frameOffset += if (frameOffset + windowFrames >= totalFrames) thisFrames else shiftFrames

                // Flush periodic timestamped segments every ~15 seconds when requested
                val elapsedSec = baseOffsetSeconds + (frameOffset * HOP_LENGTH) / SAMPLE_RATE
                if (includeTimestamps && segmentTokenIds.isNotEmpty() && elapsedSec - currentSegmentStartSec >= 15) {
                    val segText = decodeSentencePieceIds(segmentTokenIds, tokens)
                    if (segText.isNotBlank()) {
                        timestampedSegments.add(currentSegmentStartSec to segText)
                    }
                    segmentTokenIds.clear()
                    currentSegmentStartSec = elapsedSec
                }
            }

            if (includeTimestamps) {
                if (segmentTokenIds.isNotEmpty()) {
                    val segText = decodeSentencePieceIds(segmentTokenIds, tokens)
                    if (segText.isNotBlank()) {
                        timestampedSegments.add(currentSegmentStartSec to segText)
                    }
                }
                timestampedSegments.joinToString("\n") { (sec, txt) ->
                    "${WhisperOnnxEngine.formatTimestampTag(sec)} $txt"
                }.trim()
            } else {
                decodeSentencePieceIds(emittedIds, tokens)
            }
        }
    }

    private fun runRnntDecoderStep(
        env: OrtEnvironment,
        dec: OrtSession,
        targetName: String,
        targetType: OnnxJavaType,
        targetLenName: String?,
        stateNames: List<String>,
        stateShapes: List<LongArray>,
        states: List<FloatArray>,
        tokenId: Int
    ): Pair<FloatArray, List<FloatArray>>? {
        val inputs = LinkedHashMap<String, OnnxTensor>()
        return try {
            inputs[targetName] = if (targetType == OnnxJavaType.INT64) {
                OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(tokenId.toLong())), longArrayOf(1L, 1L))
            } else {
                OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(tokenId)), longArrayOf(1L, 1L))
            }
            if (targetLenName != null) {
                val lenType = (dec.inputInfo[targetLenName]?.info as? TensorInfo)?.type ?: OnnxJavaType.INT32
                inputs[targetLenName] = if (lenType == OnnxJavaType.INT64) {
                    OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(1L)), longArrayOf(1L))
                } else {
                    OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(1)), longArrayOf(1L))
                }
            }
            for (i in stateNames.indices) {
                inputs[stateNames[i]] = OnnxTensor.createTensor(env, FloatBuffer.wrap(states[i]), stateShapes[i])
            }
            dec.run(inputs).use { res ->
                val decOut = extractFloatArray(res[0] as OnnxTensor)
                val nextStates = ArrayList<FloatArray>(stateNames.size)
                // Outputs: [decoder_out, (optional target_len), next_state_0, next_state_1]
                val stateStartIdx = if (res.size() >= stateNames.size + 2) res.size() - stateNames.size else 1
                for (i in stateNames.indices) {
                    val outIdx = stateStartIdx + i
                    if (outIdx < res.size()) {
                        nextStates.add(extractFloatArray(res[outIdx] as OnnxTensor))
                    } else {
                        nextStates.add(states[i])
                    }
                }
                decOut to nextStates
            }
        } catch (_: Throwable) {
            null
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }

    private fun runRnntJoinerArgmax(
        env: OrtEnvironment,
        joiner: OrtSession,
        encName: String,
        decName: String,
        encShapeHint: LongArray?,
        decShapeHint: LongArray?,
        encFrame: FloatArray,
        decFrame: FloatArray
    ): Int {
        val encShape = resolveJoinerInputShape(encShapeHint, encFrame.size)
        val decShape = resolveJoinerInputShape(decShapeHint, decFrame.size)
        val inputs = LinkedHashMap<String, OnnxTensor>(2)
        return try {
            inputs[encName] = OnnxTensor.createTensor(env, FloatBuffer.wrap(encFrame), encShape)
            inputs[decName] = OnnxTensor.createTensor(env, FloatBuffer.wrap(decFrame), decShape)
            joiner.run(inputs).use { res ->
                val logits = extractFloatArray(res[0] as OnnxTensor)
                if (logits.isEmpty()) return -1
                var bestIdx = 0
                var bestVal = Float.NEGATIVE_INFINITY
                for (i in logits.indices) {
                    if (logits[i] > bestVal) {
                        bestVal = logits[i]
                        bestIdx = i
                    }
                }
                bestIdx
            }
        } catch (_: Throwable) {
            -1
        } finally {
            inputs.values.forEach { runCatching { it.close() } }
        }
    }

    private fun resolveNemotronPromptIndex(
        language: SpeechLanguage,
        customMeta: Map<String, String>
    ): Long {
        val autoId = customMeta["auto_prompt_id"]?.toLongOrNull() ?: 101L
        if (language == SpeechLanguage.AUTO) return autoId
        val dictRaw = customMeta["prompt_dictionary"] ?: return autoId
        val candidates = listOf(
            language.bcp47Tag,
            language.isoCode,
            language.bcp47Tag.lowercase(Locale.US),
            language.isoCode.lowercase(Locale.US)
        ).filter { it.isNotBlank() }

        // Handle JSON dictionary format: {"en-US": 0, "hi-IN": 12, ...}
        if (dictRaw.trimStart().startsWith("{")) {
            val obj = runCatching { JSONObject(dictRaw) }.getOrNull()
            if (obj != null) {
                for (c in candidates) {
                    if (obj.has(c)) return obj.optLong(c, autoId)
                }
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k.startsWith(language.isoCode + "-", ignoreCase = true) ||
                        k.equals(language.isoCode, ignoreCase = true)
                    ) {
                        return obj.optLong(k, autoId)
                    }
                }
            }
        } else {
            // Handle comma/semicolon-separated "en-US:0,hi-IN:12" format
            for (entry in dictRaw.split(',', ';', '\n')) {
                val parts = entry.split(':', '=')
                if (parts.size == 2) {
                    val key = parts[0].trim()
                    val idx = parts[1].trim().toLongOrNull() ?: continue
                    if (candidates.any { key.equals(it, ignoreCase = true) } ||
                        key.startsWith(language.isoCode + "-", ignoreCase = true)
                    ) {
                        return idx
                    }
                }
            }
        }
        return autoId
    }

    private data class NemotronLoaded(
        val enc: OrtSession,
        val dec: OrtSession,
        val joiner: OrtSession,
        val tokens: Array<String>
    )

    private fun ensureNemotronLoadedLocked(context: Context, tier: WhisperModelTier): NemotronLoaded? {
        if (loadedNemotronTierId == tier.id && nemoEncoder != null && nemoDecoder != null && nemoJoiner != null && nemoTokens != null) {
            return NemotronLoaded(nemoEncoder!!, nemoDecoder!!, nemoJoiner!!, nemoTokens!!)
        }
        close()
        val dir = WhisperOnnxEngine.getModelDir(context, tier)
        val encFile = File(dir, tier.encoderFileName)
        val decFile = File(dir, tier.decoderFileName)
        val joinerFile = tier.extraModelFileName?.let { File(dir, it) } ?: return null
        val tokFile = File(dir, tier.tokenizerFileName)
        if (!encFile.exists() || !decFile.exists() || !joinerFile.exists() || !tokFile.exists()) return null

        return runCatching {
            val env = OrtEnvironment.getEnvironment()
            val (enc, dec, joiner) = createSessionOptions().use { opts ->
                Triple(
                    env.createSession(encFile.absolutePath, opts),
                    env.createSession(decFile.absolutePath, opts),
                    env.createSession(joinerFile.absolutePath, opts)
                )
            }
            val (tokens, blankId) = parseTokensTxt(tokFile)
            nemoEncoder = enc
            nemoDecoder = dec
            nemoJoiner = joiner
            nemoTokens = tokens
            nemoBlankId = blankId
            loadedNemotronTierId = tier.id
            NemotronLoaded(enc, dec, joiner, tokens)
        }.getOrNull()
    }

    private fun parseTokensTxt(file: File): Pair<Array<String>, Int> {
        val map = HashMap<Int, String>(8192)
        var maxId = 0
        var blankId = -1
        file.forEachLine(Charsets.UTF_8) { raw ->
            val line = raw.trimEnd('\r', '\n')
            if (line.isBlank()) return@forEachLine
            val lastSpace = line.lastIndexOf(' ')
            if (lastSpace <= 0) return@forEachLine
            val token = line.substring(0, lastSpace)
            val id = line.substring(lastSpace + 1).trim().toIntOrNull() ?: return@forEachLine
            map[id] = token
            if (id > maxId) maxId = id
            if (token == "<blk>" || token == "<blank>" || token == "<epsilon>") {
                blankId = id
            }
        }
        val arr = Array(maxId + 1) { idx -> map[idx] ?: "" }
        val resolvedBlank = if (blankId >= 0) blankId else maxId
        return arr to resolvedBlank
    }

    // -------------------------------------------------------------------------
    // 2. Indic-Transcribe Core INT8 ONNX (Bodhan AI / Canary-1B-v2 AED)
    // -------------------------------------------------------------------------

    fun transcribeIndicCanary(
        context: Context,
        pcm16k: FloatArray,
        language: SpeechLanguage,
        tier: WhisperModelTier,
        includeTimestamps: Boolean = false,
        baseOffsetSeconds: Int = 0
    ): String {
        if (pcm16k.isEmpty()) return ""
        return synchronized(sessionLock) {
            val loaded = ensureCanaryLoadedLocked(context, tier) ?: return@synchronized ""
            val (enc, dec, vocab) = loaded
            val env = OrtEnvironment.getEnvironment()

            val out = StringBuilder()
            var offset = 0
            while (offset < pcm16k.size) {
                val len = min(CANARY_CHUNK_SAMPLES, pcm16k.size - offset)
                if (len < SAMPLE_RATE / 4 && offset > 0) break
                val slice = if (offset == 0 && len == pcm16k.size) pcm16k else pcm16k.copyOfRange(offset, offset + len)
                val piece = decodeCanaryChunk(env, enc, dec, vocab, slice, language)
                if (piece.isNotBlank()) {
                    if (out.isNotEmpty()) out.append(if (includeTimestamps) "\n" else " ")
                    if (includeTimestamps) {
                        val sec = baseOffsetSeconds + offset / SAMPLE_RATE
                        out.append(WhisperOnnxEngine.formatTimestampTag(sec)).append(' ')
                    }
                    out.append(piece.trim())
                }
                offset += len
            }
            out.toString().trim()
        }
    }

    private fun decodeCanaryChunk(
        env: OrtEnvironment,
        enc: OrtSession,
        dec: OrtSession,
        vocab: CanaryVocab,
        pcm16k: FloatArray,
        language: SpeechLanguage
    ): String {
        val mel = computeNemoLogMel(pcm16k, normalizePerFeature = true)
        val totalFrames = mel.size / N_MELS
        if (totalFrames <= 0) return ""

        // 1. Run Canary FastConformer encoder
        val encInputsInfo = enc.inputInfo
        val sigName = encInputsInfo.keys.firstOrNull {
            it.contains("signal", ignoreCase = true) || it.contains("feat", ignoreCase = true) || it == "x"
        } ?: encInputsInfo.keys.first()
        val lenName = encInputsInfo.keys.firstOrNull { it != sigName && it.contains("len", ignoreCase = true) }

        val encInputs = LinkedHashMap<String, OnnxTensor>(2)
        var encEmbeddings: FloatArray? = null
        var encEmbShape: LongArray? = null
        var encMask: LongArray? = null
        var encMaskFloat: FloatArray? = null
        var encMaskShape: LongArray? = null

        try {
            encInputs[sigName] = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(mel),
                longArrayOf(1L, N_MELS.toLong(), totalFrames.toLong())
            )
            if (lenName != null) {
                encInputs[lenName] = OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(longArrayOf(totalFrames.toLong())),
                    longArrayOf(1L)
                )
            }
            enc.run(encInputs).use { res ->
                val embTensor = res[0] as OnnxTensor
                encEmbShape = embTensor.info.shape
                encEmbeddings = extractFloatArray(embTensor)
                if (res.size() > 1) {
                    val second = res[1] as OnnxTensor
                    encMaskShape = second.info.shape
                    when (second.info.type) {
                        OnnxJavaType.FLOAT -> encMaskFloat = extractFloatArray(second)
                        else -> encMask = extractLongArray(second)
                    }
                }
            }
        } catch (_: Throwable) {
            return ""
        } finally {
            encInputs.values.forEach { runCatching { it.close() } }
        }

        val embeddings = encEmbeddings ?: return ""
        val embShape = encEmbShape ?: return ""
        val encTimeLen = when {
            encMaskShape != null && encMaskShape!!.size >= 2 && encMaskShape!![1] > 0L -> encMaskShape!![1].toInt()
            embShape.size >= 3 -> resolveEncLayout(embShape).second
            embShape.size == 2 -> embShape[1].toInt()
            else -> 0
        }
        if (encTimeLen <= 0) return ""

        // 2. Build Bodhan/Canary language-conditioned prompt
        val promptIds = buildCanaryPrompt(vocab, language)
        val generated = ArrayList<Int>(promptIds.size + 64)
        generated.addAll(promptIds)

        // Inspect decoder inputs dynamically
        val decInputsInfo = dec.inputInfo
        val idsInputName = decInputsInfo.keys.firstOrNull {
            it.contains("input_ids", ignoreCase = true) ||
                it.contains("token", ignoreCase = true) ||
                it.contains("decoder_input", ignoreCase = true) ||
                it == "y"
        } ?: decInputsInfo.keys.first()
        val embInputName = decInputsInfo.keys.firstOrNull {
            it != idsInputName && (it.contains("enc", ignoreCase = true) && !it.contains("mask", ignoreCase = true) && !it.contains("len", ignoreCase = true))
        } ?: decInputsInfo.keys.firstOrNull { it != idsInputName && !it.contains("mask", ignoreCase = true) }
        val maskInputName = decInputsInfo.keys.firstOrNull {
            it.contains("mask", ignoreCase = true) && (it.contains("enc", ignoreCase = true) || !it.contains("dec", ignoreCase = true))
        }
        val decMaskInputName = decInputsInfo.keys.firstOrNull {
            it != maskInputName && it.contains("mask", ignoreCase = true)
        }
        val idsType = (decInputsInfo[idsInputName]?.info as? TensorInfo)?.type ?: OnnxJavaType.INT64
        val maskType = maskInputName?.let { (decInputsInfo[it]?.info as? TensorInfo)?.type }

        // Ensure encoder mask matches expected decoder type (1s for valid encoder frames)
        val resolvedMaskShape = if (encMaskShape != null && encMaskShape!!.size >= 2) {
            encMaskShape!!
        } else {
            longArrayOf(1L, encTimeLen.toLong())
        }
        val resolvedMaskLen = productOf(resolvedMaskShape)
        val defaultLongMask = LongArray(resolvedMaskLen) { 1L }
        val defaultFloatMask = FloatArray(resolvedMaskLen) { 1f }

        val emittedTokens = ArrayList<Int>(128)
        var repeatStreak = 0
        var prevToken = -1

        val embTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(embeddings), embShape)
        val encMaskTensor = if (maskInputName != null) {
            when (maskType) {
                OnnxJavaType.FLOAT -> OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(encMaskFloat ?: defaultFloatMask),
                    resolvedMaskShape
                )
                else -> OnnxTensor.createTensor(
                    env,
                    LongBuffer.wrap(encMask?.takeIf { it.size == resolvedMaskLen } ?: defaultLongMask),
                    resolvedMaskShape
                )
            }
        } else null

        try {
            for (step in 0 until CANARY_MAX_NEW_TOKENS) {
                val seqLen = generated.size
                val decInputs = LinkedHashMap<String, OnnxTensor>(4)
                try {
                    decInputs[idsInputName] = if (idsType == OnnxJavaType.INT32) {
                        val arr = IntArray(seqLen) { generated[it] }
                        OnnxTensor.createTensor(env, IntBuffer.wrap(arr), longArrayOf(1L, seqLen.toLong()))
                    } else {
                        val arr = LongArray(seqLen) { generated[it].toLong() }
                        OnnxTensor.createTensor(env, LongBuffer.wrap(arr), longArrayOf(1L, seqLen.toLong()))
                    }
                    if (embInputName != null) {
                        decInputs[embInputName] = embTensor
                    }
                    if (maskInputName != null && encMaskTensor != null) {
                        decInputs[maskInputName] = encMaskTensor
                    }
                    if (decMaskInputName != null) {
                        val dmType = (decInputsInfo[decMaskInputName]?.info as? TensorInfo)?.type
                        decInputs[decMaskInputName] = if (dmType == OnnxJavaType.FLOAT) {
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(seqLen) { 1f }), longArrayOf(1L, seqLen.toLong()))
                        } else {
                            OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(seqLen) { 1L }), longArrayOf(1L, seqLen.toLong()))
                        }
                    }

                    val nextId = dec.run(decInputs).use { res ->
                        val logitsTensor = res[0] as OnnxTensor
                        val logits = extractFloatArray(logitsTensor)
                        val lShape = logitsTensor.info.shape
                        val vocabSize = lShape.lastOrNull()?.toInt() ?: vocab.idToToken.size
                        if (vocabSize <= 0 || logits.size < vocabSize) return@use vocab.eosId
                        val startIdx = logits.size - vocabSize
                        var best = 0
                        var bestVal = Float.NEGATIVE_INFINITY
                        for (v in 0 until vocabSize) {
                            val score = logits[startIdx + v]
                            if (score > bestVal) {
                                bestVal = score
                                best = v
                            }
                        }
                        best
                    }

                    if (nextId == vocab.eosId || nextId < 0) break
                    if (nextId == prevToken) {
                        repeatStreak++
                        if (repeatStreak >= 6) break
                    } else {
                        repeatStreak = 0
                        prevToken = nextId
                    }
                    generated.add(nextId)
                    emittedTokens.add(nextId)
                } finally {
                    // Close only per-step tensors (keep shared embTensor and encMaskTensor alive)
                    for ((k, t) in decInputs) {
                        if (k != embInputName && k != maskInputName) {
                            runCatching { t.close() }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Return any partial transcript decoded before error
        } finally {
            runCatching { embTensor.close() }
            runCatching { encMaskTensor?.close() }
        }

        return decodeSentencePieceIds(emittedTokens, vocab.idToToken)
    }

    private fun buildCanaryPrompt(vocab: CanaryVocab, language: SpeechLanguage): List<Int> {
        val supportedIndic = setOf(
            "as", "bn", "brx", "doi", "gu", "hi", "kn", "ks", "kok", "mai",
            "ml", "mni", "mr", "ne", "or", "pa", "sa", "sat", "sd", "ta",
            "te", "ur", "en", "bho", "bhb"
        )
        val langCode = when {
            language.isoCode in supportedIndic -> language.isoCode
            else -> "hi" // Default to Hindi for AUTO on Indic-Transcribe Core
        }
        val langTok = "<|$langCode|>"
        val desired = listOf(
            "<|startofcontext|>",
            "<|startoftranscript|>",
            "<|emo:undefined|>",
            langTok,
            langTok,
            "<|pnc|>",
            "<|noitn|>",
            "<|noromanized|>",
            "<|notimestamp|>",
            "<|nodiarize|>"
        )
        val ids = ArrayList<Int>(desired.size)
        for (tok in desired) {
            vocab.tokenToId[tok]?.let { ids.add(it) }
        }
        if (ids.isEmpty()) {
            vocab.tokenToId["<|startoftranscript|>"]?.let { ids.add(it) }
        }
        return ids
    }

    private data class CanaryLoaded(
        val enc: OrtSession,
        val dec: OrtSession,
        val vocab: CanaryVocab
    )

    private fun ensureCanaryLoadedLocked(context: Context, tier: WhisperModelTier): CanaryLoaded? {
        if (loadedCanaryTierId == tier.id && canaryEncoder != null && canaryDecoder != null && canaryVocab != null) {
            return CanaryLoaded(canaryEncoder!!, canaryDecoder!!, canaryVocab!!)
        }
        close()
        val dir = WhisperOnnxEngine.getModelDir(context, tier)
        val encFile = File(dir, tier.encoderFileName)
        val decFile = File(dir, tier.decoderFileName)
        val vocabFile = File(dir, tier.tokenizerFileName)
        if (!encFile.exists() || !decFile.exists() || !vocabFile.exists()) return null

        return runCatching {
            val env = OrtEnvironment.getEnvironment()
            val (enc, dec) = createSessionOptions().use { opts ->
                env.createSession(encFile.absolutePath, opts) to
                    env.createSession(decFile.absolutePath, opts)
            }
            val vocab = parseBodhanVocabJson(vocabFile)
            canaryEncoder = enc
            canaryDecoder = dec
            canaryVocab = vocab
            loadedCanaryTierId = tier.id
            CanaryLoaded(enc, dec, vocab)
        }.getOrNull()
    }

    private fun parseBodhanVocabJson(file: File): CanaryVocab {
        val text = file.readText(Charsets.UTF_8).trim()
        val idToToken: Array<String>
        val tokenToId = HashMap<String, Int>(8192)

        if (text.startsWith("[")) {
            val arr = JSONArray(text)
            idToToken = Array(arr.length()) { idx ->
                val tok = arr.optString(idx, "")
                tokenToId[tok] = idx
                tok
            }
        } else {
            val obj = JSONObject(text)
            val vocabObj = obj.optJSONObject("vocab") ?: obj
            var maxId = 0
            val tmp = HashMap<Int, String>(8192)
            val keys = vocabObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val asInt = k.toIntOrNull()
                if (asInt != null) {
                    val v = vocabObj.optString(k, "")
                    tmp[asInt] = v
                    if (asInt > maxId) maxId = asInt
                } else {
                    val id = vocabObj.optInt(k, -1)
                    if (id >= 0) {
                        tmp[id] = k
                        if (id > maxId) maxId = id
                    }
                }
            }
            idToToken = Array(maxId + 1) { idx ->
                val tok = tmp[idx] ?: ""
                if (tok.isNotEmpty()) tokenToId[tok] = idx
                tok
            }
        }

        val eosId = tokenToId["<|endoftext|>"]
            ?: tokenToId["</s>"]
            ?: tokenToId["<eos>"]
            ?: 3
        return CanaryVocab(idToToken, tokenToId, eosId)
    }

    // -------------------------------------------------------------------------
    // Shared NeMo 128-bin Log-Mel Filterbank + SentencePiece & Tensor Utilities
    // -------------------------------------------------------------------------

    private val hannWindow: FloatArray by lazy {
        FloatArray(WIN_LENGTH) { n ->
            (0.5 - 0.5 * cos(2.0 * PI * n / WIN_LENGTH)).toFloat()
        }
    }

    private val melFilterbank128: Array<FloatArray> by lazy {
        buildSlaneyMelFilterbank(N_MELS, N_FFT, SAMPLE_RATE)
    }

    /**
     * Computes NeMo-compatible 128-bin log-mel spectrogram in `[N_MELS, numFrames]` row-major order.
     */
    private fun computeNemoLogMel(
        pcm: FloatArray,
        normalizePerFeature: Boolean
    ): FloatArray {
        val n = pcm.size
        if (n == 0) return FloatArray(0)
        // Pre-emphasis filter: y[t] = x[t] - 0.97 * x[t-1]
        val pre = FloatArray(n)
        pre[0] = pcm[0]
        for (i in 1 until n) {
            pre[i] = pcm[i] - PREEMPH * pcm[i - 1]
        }

        val numFrames = max(1, (n / HOP_LENGTH) + 1)
        val pad = N_FFT / 2
        val bins = N_FFT / 2 + 1
        val out = FloatArray(N_MELS * numFrames)
        val re = FloatArray(N_FFT)
        val im = FloatArray(N_FFT)
        val magSq = FloatArray(bins)
        val win = hannWindow
        val fb = melFilterbank128

        for (frame in 0 until numFrames) {
            val center = frame * HOP_LENGTH
            val start = center - pad
            re.fill(0f)
            im.fill(0f)
            val winOffset = (N_FFT - WIN_LENGTH) / 2
            for (k in 0 until WIN_LENGTH) {
                val idx = start + winOffset + k
                val sample = when {
                    idx < 0 -> pre[min(-idx, n - 1)]
                    idx >= n -> pre[max(0, 2 * n - 2 - idx)]
                    else -> pre[idx]
                }
                re[winOffset + k] = sample * win[k]
            }
            fftRadix2(re, im)
            for (b in 0 until bins) {
                magSq[b] = re[b] * re[b] + im[b] * im[b]
            }
            for (m in 0 until N_MELS) {
                val weights = fb[m]
                var energy = 0f
                for (b in 0 until bins) {
                    energy += weights[b] * magSq[b]
                }
                out[m * numFrames + frame] = ln(energy + LOG_ZERO_GUARD)
            }
        }

        if (normalizePerFeature && numFrames > 1) {
            for (m in 0 until N_MELS) {
                val base = m * numFrames
                var sum = 0.0
                for (t in 0 until numFrames) sum += out[base + t]
                val mean = (sum / numFrames).toFloat()
                var varSum = 0.0
                for (t in 0 until numFrames) {
                    val d = out[base + t] - mean
                    varSum += d * d
                }
                val std = sqrt(varSum / (numFrames - 1)).toFloat() + 1e-5f
                for (t in 0 until numFrames) {
                    out[base + t] = (out[base + t] - mean) / std
                }
            }
        }
        return out
    }

    private fun buildSlaneyMelFilterbank(nMels: Int, nFft: Int, sr: Int): Array<FloatArray> {
        val bins = nFft / 2 + 1
        fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
        fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

        val minMel = hzToMel(0.0)
        val maxMel = hzToMel(sr / 2.0)
        val melPoints = DoubleArray(nMels + 2) { i ->
            minMel + (maxMel - minMel) * i / (nMels + 1)
        }
        val hzPoints = DoubleArray(nMels + 2) { i -> melToHz(melPoints[i]) }
        val binFreqs = DoubleArray(bins) { b -> b.toDouble() * sr / nFft }

        return Array(nMels) { m ->
            val left = hzPoints[m]
            val center = hzPoints[m + 1]
            val right = hzPoints[m + 2]
            val enorm = 2.0 / max(1e-6, right - left)
            FloatArray(bins) { b ->
                val f = binFreqs[b]
                val w = when {
                    f >= left && f <= center && center > left -> (f - left) / (center - left)
                    f > center && f <= right && right > center -> (right - f) / (right - center)
                    else -> 0.0
                }
                (w * enorm).toFloat()
            }
        }
    }

    private fun fftRadix2(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wLenRe = cos(ang).toFloat()
            val wLenIm = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                val half = len shr 1
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextWRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun decodeSentencePieceIds(ids: List<Int>, vocab: Array<String>): String {
        if (ids.isEmpty()) return ""
        val sb = StringBuilder(ids.size * 4)
        for (id in ids) {
            if (id !in vocab.indices) continue
            val tok = vocab[id]
            if (tok.isEmpty()) continue
            if (tok.startsWith("<|") && tok.endsWith("|>")) continue
            if (tok.startsWith("<") && tok.endsWith(">") && tok.length <= 12) continue
            sb.append(tok.replace('\u2581', ' '))
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun createSessionOptions(): OrtSession.SessionOptions =
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }

    private fun resolveEncLayout(shape: LongArray): Triple<Int, Int, Boolean> {
        if (shape.size < 3) return Triple(1024, 1, true)
        val d1 = shape[1].toInt()
        val d2 = shape[2].toInt()
        // FastConformer encoder output is typically [1, 1024, T_enc] (channel-first)
        return if (d1 >= 256 && d1 > d2) {
            Triple(d1, d2, true)
        } else {
            Triple(d2, d1, false)
        }
    }

    private fun productOf(shape: LongArray): Int {
        var acc = 1L
        for (d in shape) acc *= max(1L, d)
        return acc.toInt()
    }

    private fun resolveJoinerInputShape(hint: LongArray?, dim: Int): LongArray {
        val d = dim.toLong()
        return when (hint?.size) {
            2 -> longArrayOf(1L, d)
            3 -> if (hint[1] == 1L || hint[2] == d) longArrayOf(1L, 1L, d) else longArrayOf(1L, d, 1L)
            else -> longArrayOf(1L, d, 1L)
        }
    }

    private fun extractFloatArray(tensor: OnnxTensor): FloatArray {
        val fb = tensor.floatBuffer ?: return FloatArray(0)
        val out = FloatArray(fb.remaining())
        fb.get(out)
        return out
    }

    private fun extractLongArray(tensor: OnnxTensor): LongArray {
        return when (tensor.info.type) {
            OnnxJavaType.INT64 -> {
                val lb = tensor.longBuffer ?: return LongArray(0)
                LongArray(lb.remaining()).also { lb.get(it) }
            }
            OnnxJavaType.INT32 -> {
                val ib = tensor.intBuffer ?: return LongArray(0)
                val tmp = IntArray(ib.remaining()).also { ib.get(it) }
                LongArray(tmp.size) { tmp[it].toLong() }
            }
            OnnxJavaType.BOOL, OnnxJavaType.INT8, OnnxJavaType.UINT8 -> {
                val bb = tensor.byteBuffer ?: return LongArray(0)
                val tmp = ByteArray(bb.remaining()).also { bb.get(it) }
                LongArray(tmp.size) { if (tmp[it].toInt() != 0) 1L else 0L }
            }
            OnnxJavaType.FLOAT -> {
                val fb = tensor.floatBuffer ?: return LongArray(0)
                val tmp = FloatArray(fb.remaining()).also { fb.get(it) }
                LongArray(tmp.size) { if (tmp[it] > 0.5f) 1L else 0L }
            }
            else -> LongArray(0)
        }
    }

    private fun extractLongScalar(tensor: OnnxTensor): Long {
        return when (tensor.info.type) {
            OnnxJavaType.INT32 -> tensor.intBuffer?.let { if (it.hasRemaining()) it.get().toLong() else 0L } ?: 0L
            OnnxJavaType.INT64 -> tensor.longBuffer?.let { if (it.hasRemaining()) it.get() else 0L } ?: 0L
            else -> 0L
        }
    }
}
