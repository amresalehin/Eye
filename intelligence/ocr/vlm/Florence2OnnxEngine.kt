package com.amresalehin.emregallery.intelligence.ocr.vlm

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis
import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * On-device ONNX Runtime inference engine for Microsoft **Florence-2** (`Florence-2-base-ft`
 * and `Florence-2-large-ft`, INT8 quantized).
 *
 * Executes the 4-stage Florence-2 ONNX graph:
 * 1. `vision_encoder_int8.onnx`: `pixel_values [1, 3, 768, 768]` -> `image_features [1, 577, d_model]`
 * 2. `embed_tokens_int8.onnx`: `input_ids [1, seq]` -> `inputs_embeds [1, seq, d_model]`
 * 3. `encoder_model_int8.onnx`: `[image_features; text_embeds]` -> `last_hidden_state`
 * 4. `decoder_model_merged_int8.onnx`: KV-cached greedy autoregressive decoding with 3-gram repeat blocking
 *
 * Reuses `image_features` across `<MORE_DETAILED_CAPTION>` and `<OD>` in [analyzeImage] so
 * the DaViT vision encoder runs only once per photo.
 */
object Florence2OnnxEngine {

    data class RequiredModelFile(
        val remoteRelativePath: String,
        val localFileName: String,
        val isJson: Boolean = false
    )

    val REQUIRED_FILES: List<RequiredModelFile> = listOf(
        RequiredModelFile("onnx/vision_encoder_int8.onnx", "vision_encoder_int8.onnx"),
        RequiredModelFile("onnx/embed_tokens_int8.onnx", "embed_tokens_int8.onnx"),
        RequiredModelFile("onnx/encoder_model_int8.onnx", "encoder_model_int8.onnx"),
        RequiredModelFile("onnx/decoder_model_merged_int8.onnx", "decoder_model_merged_int8.onnx"),
        RequiredModelFile("tokenizer.json", "tokenizer.json", isJson = true)
    )

    private const val IMAGE_SIZE = 768
    private const val DECODER_START_TOKEN_ID = 2
    private const val FORCED_BOS_TOKEN_ID = 0
    private const val EOS_TOKEN_ID = 2
    private const val NO_REPEAT_NGRAM_SIZE = 3

    private val IMAGENET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val IMAGENET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    // Task prompts from Microsoft Florence-2 preprocessor_config.json
    private const val PROMPT_MORE_DETAILED_CAPTION = "Describe with a paragraph what is shown in the image."
    private const val PROMPT_DETAILED_CAPTION = "Describe in detail what is shown in the image."
    private const val PROMPT_OD = "Locate the objects with category name in the image."
    private const val PROMPT_OCR = "What is the text in the image?"

    private class LoadedRuntime(
        val model: DeepReadModel,
        val visionSession: OrtSession,
        val embedSession: OrtSession,
        val encoderSession: OrtSession,
        val decoderSession: OrtSession,
        val tokenizer: Florence2Tokenizer,
        val numDecoderLayers: Int,
        val numHeads: Int,
        val headDim: Int
    ) {
        fun closeQuietly() {
            runCatching { visionSession.close() }
            runCatching { embedSession.close() }
            runCatching { encoderSession.close() }
            runCatching { decoderSession.close() }
        }
    }

    private val lock = ReentrantReadWriteLock()
    @Volatile
    private var loaded: LoadedRuntime? = null

    fun release() {
        val writeLock = lock.writeLock()
        writeLock.lock()
        try {
            loaded?.closeQuietly()
            loaded = null
        } finally {
            writeLock.unlock()
        }
    }

    fun analyzeImage(
        context: Context,
        mediaUri: String,
        bitmap: Bitmap,
        model: DeepReadModel
    ): AiMediaAnalysis = withRuntime(context, model) { rt ->
        val imageFeatures = encodeVision(rt, bitmap)
        val detailedCaption = runTaskWithImageFeatures(
            rt = rt,
            imageFeatures = imageFeatures,
            taskPrompt = PROMPT_MORE_DETAILED_CAPTION,
            maxNewTokens = 160,
            stripLocTokens = true
        )
        val odRaw = runCatching {
            runTaskWithImageFeatures(
                rt = rt,
                imageFeatures = imageFeatures,
                taskPrompt = PROMPT_OD,
                maxNewTokens = 96,
                stripLocTokens = false
            )
        }.getOrDefault("")
        parseFlorence2Analysis(
            mediaUri = mediaUri,
            detailedCaption = detailedCaption,
            odRawOutput = odRaw,
            modelUsed = model.id
        )
    }

    fun askAboutImage(
        context: Context,
        bitmap: Bitmap,
        question: String,
        model: DeepReadModel
    ): String = withRuntime(context, model) { rt ->
        val qLower = question.trim().lowercase(Locale.ROOT)
        val taskPrompt = when {
            qLower.contains("text") || qLower.contains("ocr") ||
                qLower.contains("read") || qLower.contains("transcribe") ||
                qLower.contains("say") || qLower.contains("written") -> PROMPT_OCR
            qLower.contains("object") || qLower.contains("list") ||
                qLower.contains("detect") -> PROMPT_OD
            else -> PROMPT_MORE_DETAILED_CAPTION
        }
        val imageFeatures = encodeVision(rt, bitmap)
        val raw = runTaskWithImageFeatures(
            rt = rt,
            imageFeatures = imageFeatures,
            taskPrompt = taskPrompt,
            maxNewTokens = 192,
            stripLocTokens = taskPrompt != PROMPT_OD
        )
        if (taskPrompt == PROMPT_OD) {
            val labels = extractOdLabels(raw)
            if (labels.isNotEmpty()) {
                "Detected objects: ${labels.joinToString(", ")}."
            } else {
                raw.replace(LOC_TOKEN_REGEX, " ").replace(Regex("\\s+"), " ").trim()
            }
        } else {
            raw.trim()
        }
    }

    fun describeForKnowledge(
        context: Context,
        bitmap: Bitmap,
        model: DeepReadModel
    ): String = withRuntime(context, model) { rt ->
        val imageFeatures = encodeVision(rt, bitmap)
        runTaskWithImageFeatures(
            rt = rt,
            imageFeatures = imageFeatures,
            taskPrompt = PROMPT_DETAILED_CAPTION,
            maxNewTokens = 192,
            stripLocTokens = true
        ).trim()
    }

    private inline fun <T> withRuntime(
        context: Context,
        model: DeepReadModel,
        block: (LoadedRuntime) -> T
    ): T {
        val readLock = lock.readLock()
        val writeLock = lock.writeLock()

        readLock.lock()
        var rt = loaded?.takeIf { it.model == model }
        if (rt == null) {
            readLock.unlock()
            writeLock.lock()
            try {
                rt = loaded?.takeIf { it.model == model }
                if (rt == null) {
                    loaded?.closeQuietly()
                    loaded = null
                    rt = loadRuntime(context, model)
                    loaded = rt
                }
                readLock.lock()
            } finally {
                writeLock.unlock()
            }
        }
        return try {
            block(checkNotNull(rt))
        } finally {
            readLock.unlock()
        }
    }

    private fun loadRuntime(context: Context, model: DeepReadModel): LoadedRuntime {
        val dir = DeepReadModelManager.getModelDir(context, model)
        val visionFile = File(dir, "vision_encoder_int8.onnx")
        val embedFile = File(dir, "embed_tokens_int8.onnx")
        val encoderFile = File(dir, "encoder_model_int8.onnx")
        val decoderFile = File(dir, "decoder_model_merged_int8.onnx")
        val tokenizerFile = File(dir, "tokenizer.json")

        require(
            visionFile.isFile && embedFile.isFile && encoderFile.isFile &&
                decoderFile.isFile && tokenizerFile.isFile
        ) {
            "${model.title} is not downloaded. Install it in AI & API Key Settings → Models."
        }

        val env = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        var visionSession: OrtSession? = null
        var embedSession: OrtSession? = null
        var encoderSession: OrtSession? = null
        var decoderSession: OrtSession? = null
        try {
            visionSession = env.createSession(visionFile.absolutePath, opts)
            embedSession = env.createSession(embedFile.absolutePath, opts)
            encoderSession = env.createSession(encoderFile.absolutePath, opts)
            decoderSession = env.createSession(decoderFile.absolutePath, opts)
            val tokenizer = Florence2Tokenizer.loadFromFile(tokenizerFile)

            // Inspect decoder input metadata to infer (numLayers, numHeads, headDim) automatically
            // for both Florence-2-base (6, 12, 64) and Florence-2-large (12, 16, 64).
            var maxLayerIdx = -1
            var numHeads = if (model == DeepReadModel.FLORENCE2_LARGE_FT) 16 else 12
            var headDim = 64
            for ((name, nodeInfo) in decoderSession.inputInfo) {
                if (name.startsWith("past_key_values.") && name.endsWith(".decoder.key")) {
                    val parts = name.split('.')
                    val layerIdx = parts.getOrNull(1)?.toIntOrNull()
                    if (layerIdx != null && layerIdx > maxLayerIdx) {
                        maxLayerIdx = layerIdx
                    }
                    val tensorInfo = nodeInfo.info as? TensorInfo
                    val shape = tensorInfo?.shape
                    if (shape != null && shape.size == 4) {
                        if (shape[1] > 0) numHeads = shape[1].toInt()
                        if (shape[3] > 0) headDim = shape[3].toInt()
                    }
                }
            }
            val numLayers = if (maxLayerIdx >= 0) {
                maxLayerIdx + 1
            } else if (model == DeepReadModel.FLORENCE2_LARGE_FT) {
                12
            } else {
                6
            }

            return LoadedRuntime(
                model = model,
                visionSession = visionSession,
                embedSession = embedSession,
                encoderSession = encoderSession,
                decoderSession = decoderSession,
                tokenizer = tokenizer,
                numDecoderLayers = numLayers,
                numHeads = numHeads,
                headDim = headDim
            )
        } catch (t: Throwable) {
            runCatching { visionSession?.close() }
            runCatching { embedSession?.close() }
            runCatching { encoderSession?.close() }
            runCatching { decoderSession?.close() }
            throw t
        } finally {
            opts.close()
        }
    }

    private data class VisionFeatures(
        val data: FloatArray,
        val seqLen: Int,
        val hiddenDim: Int
    )

    private fun encodeVision(rt: LoadedRuntime, bitmap: Bitmap): VisionFeatures {
        val env = OrtEnvironment.getEnvironment()
        val pixelValues = preprocessBitmap(bitmap)
        val shape = longArrayOf(1L, 3L, IMAGE_SIZE.toLong(), IMAGE_SIZE.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(pixelValues), shape).use { inputTensor ->
            rt.visionSession.run(mapOf("pixel_values" to inputTensor)).use { result ->
                val outTensor = result[0] as OnnxTensor
                val outShape = outTensor.info.shape
                val seqLen = outShape[1].toInt()
                val hiddenDim = outShape[2].toInt()
                val buf = outTensor.floatBuffer
                val data = FloatArray(buf.remaining())
                buf.get(data)
                return VisionFeatures(data = data, seqLen = seqLen, hiddenDim = hiddenDim)
            }
        }
    }

    private fun embedTokens(rt: LoadedRuntime, tokenIds: LongArray): Pair<FloatArray, Int> {
        val env = OrtEnvironment.getEnvironment()
        val shape = longArrayOf(1L, tokenIds.size.toLong())
        OnnxTensor.createTensor(env, LongBuffer.wrap(tokenIds), shape).use { inputTensor ->
            rt.embedSession.run(mapOf("input_ids" to inputTensor)).use { result ->
                val outTensor = result[0] as OnnxTensor
                val hiddenDim = outTensor.info.shape[2].toInt()
                val buf = outTensor.floatBuffer
                val data = FloatArray(buf.remaining())
                buf.get(data)
                return data to hiddenDim
            }
        }
    }

    private fun runTaskWithImageFeatures(
        rt: LoadedRuntime,
        imageFeatures: VisionFeatures,
        taskPrompt: String,
        maxNewTokens: Int,
        stripLocTokens: Boolean
    ): String {
        val env = OrtEnvironment.getEnvironment()
        val promptIds = rt.tokenizer.encode(taskPrompt, addSpecialTokens = true)
        val (textEmbeds, _) = embedTokens(rt, promptIds)

        val totalSeqLen = imageFeatures.seqLen + promptIds.size
        val hiddenDim = imageFeatures.hiddenDim
        val mergedEmbeds = FloatArray(totalSeqLen * hiddenDim)
        System.arraycopy(imageFeatures.data, 0, mergedEmbeds, 0, imageFeatures.data.size)
        System.arraycopy(textEmbeds, 0, mergedEmbeds, imageFeatures.data.size, textEmbeds.size)

        val encoderMask = LongArray(totalSeqLen) { 1L }
        val encoderHiddenStates: FloatArray

        OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(mergedEmbeds),
            longArrayOf(1L, totalSeqLen.toLong(), hiddenDim.toLong())
        ).use { embedsTensor ->
            OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(encoderMask),
                longArrayOf(1L, totalSeqLen.toLong())
            ).use { maskTensor ->
                rt.encoderSession.run(
                    mapOf(
                        "inputs_embeds" to embedsTensor,
                        "attention_mask" to maskTensor
                    )
                ).use { encOut ->
                    val hiddenTensor = encOut[0] as OnnxTensor
                    val buf = hiddenTensor.floatBuffer
                    encoderHiddenStates = FloatArray(buf.remaining())
                    buf.get(encoderHiddenStates)
                }
            }
        }

        val generated = ArrayList<Int>(maxNewTokens)
        generated.add(DECODER_START_TOKEN_ID)

        val numLayers = rt.numDecoderLayers
        val numHeads = rt.numHeads
        val headDim = rt.headDim

        // Cached KV tensors across decoding steps
        var decKeys: Array<FloatArray> = Array(numLayers) { FloatArray(0) }
        var decVals: Array<FloatArray> = Array(numLayers) { FloatArray(0) }
        var encKeys: Array<FloatArray> = Array(numLayers) { FloatArray(0) }
        var encVals: Array<FloatArray> = Array(numLayers) { FloatArray(0) }
        var pastDecLen = 0
        var pastEncLen = 0

        OnnxTensor.createTensor(
            env,
            LongBuffer.wrap(encoderMask),
            longArrayOf(1L, totalSeqLen.toLong())
        ).use { encMaskTensor ->
            OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(encoderHiddenStates),
                longArrayOf(1L, totalSeqLen.toLong(), hiddenDim.toLong())
            ).use { encHiddenTensor ->
                OnnxTensor.createTensor(env, booleanArrayOf(false)).use { falseFlag ->
                    OnnxTensor.createTensor(env, booleanArrayOf(true)).use { trueFlag ->
                        for (step in 0 until maxNewTokens) {
                            val currentTokenId = generated.last().toLong()
                            val (stepEmbeds, _) = embedTokens(rt, longArrayOf(currentTokenId))
                            val tempTensors = ArrayList<OnnxTensor>(numLayers * 4 + 1)
                            val nextTokenId: Int
                            try {
                                val stepEmbedTensor = OnnxTensor.createTensor(
                                    env,
                                    FloatBuffer.wrap(stepEmbeds),
                                    longArrayOf(1L, 1L, hiddenDim.toLong())
                                )
                                tempTensors.add(stepEmbedTensor)

                                val inputs = HashMap<String, OnnxTensor>(numLayers * 4 + 4)
                                inputs["encoder_attention_mask"] = encMaskTensor
                                inputs["encoder_hidden_states"] = encHiddenTensor
                                inputs["inputs_embeds"] = stepEmbedTensor
                                inputs["use_cache_branch"] = if (step == 0) falseFlag else trueFlag

                                val decShape = longArrayOf(1L, numHeads.toLong(), pastDecLen.toLong(), headDim.toLong())
                                val encShape = longArrayOf(1L, numHeads.toLong(), pastEncLen.toLong(), headDim.toLong())
                                for (i in 0 until numLayers) {
                                    val dk = OnnxTensor.createTensor(env, FloatBuffer.wrap(decKeys[i]), decShape)
                                    tempTensors.add(dk)
                                    val dv = OnnxTensor.createTensor(env, FloatBuffer.wrap(decVals[i]), decShape)
                                    tempTensors.add(dv)
                                    val ek = OnnxTensor.createTensor(env, FloatBuffer.wrap(encKeys[i]), encShape)
                                    tempTensors.add(ek)
                                    val ev = OnnxTensor.createTensor(env, FloatBuffer.wrap(encVals[i]), encShape)
                                    tempTensors.add(ev)
                                    inputs["past_key_values.$i.decoder.key"] = dk
                                    inputs["past_key_values.$i.decoder.value"] = dv
                                    inputs["past_key_values.$i.encoder.key"] = ek
                                    inputs["past_key_values.$i.encoder.value"] = ev
                                }

                                rt.decoderSession.run(inputs).use { decResult ->
                                    val logitsTensor = decResult["logits"].get() as OnnxTensor
                                    val logitsBuf = logitsTensor.floatBuffer
                                    val vocabSize = logitsTensor.info.shape.last().toInt()
                                    val logits = FloatArray(vocabSize)
                                    logitsBuf.position(logitsBuf.remaining() - vocabSize)
                                    logitsBuf.get(logits)

                                    nextTokenId = if (step == 0) {
                                        FORCED_BOS_TOKEN_ID
                                    } else {
                                        selectNextToken(logits, generated)
                                    }

                                    // Update decoder KV cache every step
                                    val nextDecKeys = Array(numLayers) { i ->
                                        val t = decResult["present.$i.decoder.key"].get() as OnnxTensor
                                        val b = t.floatBuffer
                                        FloatArray(b.remaining()).also { b.get(it) }
                                    }
                                    val nextDecVals = Array(numLayers) { i ->
                                        val t = decResult["present.$i.decoder.value"].get() as OnnxTensor
                                        val b = t.floatBuffer
                                        FloatArray(b.remaining()).also { b.get(it) }
                                    }
                                    decKeys = nextDecKeys
                                    decVals = nextDecVals
                                    pastDecLen += 1

                                    // Populate encoder cross-attention KV cache on step 0 and reuse thereafter
                                    if (step == 0) {
                                        encKeys = Array(numLayers) { i ->
                                            val t = decResult["present.$i.encoder.key"].get() as OnnxTensor
                                            val b = t.floatBuffer
                                            FloatArray(b.remaining()).also { b.get(it) }
                                        }
                                        encVals = Array(numLayers) { i ->
                                            val t = decResult["present.$i.encoder.value"].get() as OnnxTensor
                                            val b = t.floatBuffer
                                            FloatArray(b.remaining()).also { b.get(it) }
                                        }
                                        pastEncLen = totalSeqLen
                                    }
                                }
                            } finally {
                                for (t in tempTensors) {
                                    runCatching { t.close() }
                                }
                            }

                            generated.add(nextTokenId)
                            if (step > 0 && nextTokenId == EOS_TOKEN_ID) {
                                break
                            }
                        }
                    }
                }
            }
        }

        return rt.tokenizer.decode(
            tokenIds = generated.toIntArray(),
            skipSpecialTokens = true,
            stripLocTokens = stripLocTokens
        ).trim()
    }

    private fun selectNextToken(logits: FloatArray, generated: List<Int>): Int {
        // Enforce no_repeat_ngram_size = 3 to avoid repetitive phrases on small models.
        val banned = if (generated.size >= NO_REPEAT_NGRAM_SIZE - 1) {
            val prefixLen = NO_REPEAT_NGRAM_SIZE - 1
            val tailStart = generated.size - prefixLen
            val set = HashSet<Int>(8)
            for (i in 0 until tailStart) {
                var matches = true
                for (k in 0 until prefixLen) {
                    if (generated[i + k] != generated[tailStart + k]) {
                        matches = false
                        break
                    }
                }
                if (matches) {
                    set.add(generated[i + prefixLen])
                }
            }
            set
        } else {
            emptySet()
        }

        var bestIdx = EOS_TOKEN_ID
        var bestVal = Float.NEGATIVE_INFINITY
        for (i in logits.indices) {
            if (i in banned) continue
            val v = logits[i]
            if (v > bestVal) {
                bestVal = v
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun preprocessBitmap(bitmap: Bitmap): FloatArray {
        val scaled = if (bitmap.width == IMAGE_SIZE && bitmap.height == IMAGE_SIZE) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, IMAGE_SIZE, IMAGE_SIZE, true)
        }
        val pixels = IntArray(IMAGE_SIZE * IMAGE_SIZE)
        try {
            scaled.getPixels(pixels, 0, IMAGE_SIZE, 0, 0, IMAGE_SIZE, IMAGE_SIZE)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }

        val planeSize = IMAGE_SIZE * IMAGE_SIZE
        val out = FloatArray(3 * planeSize)
        val inv255 = 1f / 255f
        val meanR = IMAGENET_MEAN[0]
        val meanG = IMAGENET_MEAN[1]
        val meanB = IMAGENET_MEAN[2]
        val invStdR = 1f / IMAGENET_STD[0]
        val invStdG = 1f / IMAGENET_STD[1]
        val invStdB = 1f / IMAGENET_STD[2]

        for (i in 0 until planeSize) {
            val px = pixels[i]
            val r = ((px shr 16) and 0xFF) * inv255
            val g = ((px shr 8) and 0xFF) * inv255
            val b = (px and 0xFF) * inv255
            out[i] = (r - meanR) * invStdR
            out[planeSize + i] = (g - meanG) * invStdG
            out[2 * planeSize + i] = (b - meanB) * invStdB
        }
        return out
    }

    private val LOC_TOKEN_REGEX = Regex("<loc_\\d+>")
    private val OD_ITEM_REGEX = Regex("([^<>]+?)(?:<loc_\\d+>){4}")

    internal fun extractOdLabels(odRawOutput: String): List<String> {
        if (odRawOutput.isBlank()) return emptyList()
        val labels = LinkedHashSet<String>()
        for (match in OD_ITEM_REGEX.findAll(odRawOutput)) {
            val label = match.groupValues[1].trim()
                .replace(Regex("\\s+"), " ")
                .trim(',', '.', ';', ':')
            if (label.length in 2..40) {
                labels.add(label)
            }
        }
        return labels.toList()
    }

    internal fun parseFlorence2Analysis(
        mediaUri: String,
        detailedCaption: String,
        odRawOutput: String,
        modelUsed: String
    ): AiMediaAnalysis {
        val cleanCaption = detailedCaption
            .replace(LOC_TOKEN_REGEX, "")
            .replace(Regex("\\s+"), " ")
            .trim()
        require(cleanCaption.isNotBlank() || odRawOutput.isNotBlank()) {
            "Florence-2 returned empty visual output."
        }

        val odLabels = extractOdLabels(odRawOutput)
        val firstSentence = cleanCaption
            .substringBefore('.')
            .substringBefore('\n')
            .trim()
        val titleWords = firstSentence
            .replace(Regex("^(The image shows|This image shows|A photo of|An image of|There is|There are)\\s+", RegexOption.IGNORE_CASE), "")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .take(6)
        val rawTitle = titleWords.joinToString(" ")
            .trimEnd(',', ';', ':')
            .ifBlank { odLabels.firstOrNull().orEmpty().ifBlank { "Analyzed Image" } }
        val cleanTitle = rawTitle.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString()
        }.take(64)

        val candidateTags = ArrayList<String>(10)
        candidateTags.addAll(odLabels.take(8))
        if (candidateTags.size < 4 && cleanCaption.isNotBlank()) {
            val fallbackWords = cleanCaption
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9\\s-]"), " ")
                .split(Regex("\\s+"))
                .filter { it.length >= 4 && it !in CAPTION_STOPWORDS }
                .distinct()
            for (word in fallbackWords) {
                if (candidateTags.size >= 6) break
                candidateTags.add(word)
            }
        }

        val normalizedTags = MetadataNameNormalizer.normalizeTags(candidateTags).take(8)
        val inferredCollections = inferCollections(cleanCaption, normalizedTags)
        val normalizedCollections = MetadataNameNormalizer.normalizeCollectionNames(inferredCollections).take(3)

        return AiMediaAnalysis(
            mediaUri = mediaUri,
            title = cleanTitle,
            description = cleanCaption.ifBlank { "Detected: ${normalizedTags.joinToString(", ")}." },
            tags = normalizedTags,
            suggestedCollection = normalizedCollections.firstOrNull().orEmpty(),
            suggestedCollections = normalizedCollections,
            modelUsed = modelUsed,
            status = AiMediaAnalysis.STATUS_COMPLETED
        )
    }

    private fun inferCollections(caption: String, tags: List<String>): List<String> {
        val hay = (caption + " " + tags.joinToString(" ")).lowercase(Locale.ROOT)
        val albums = LinkedHashSet<String>()
        if (anyKeyword(hay, "dog", "cat", "puppy", "kitten", "pet", "bird", "animal")) albums.add("Pets & Animals")
        if (anyKeyword(hay, "food", "coffee", "cake", "pizza", "meal", "dish", "restaurant", "plate", "drink", "dessert")) albums.add("Food & Drinks")
        if (anyKeyword(hay, "beach", "mountain", "sunset", "ocean", "lake", "forest", "tree", "flower", "sky", "landscape")) albums.add("Nature & Landscapes")
        if (anyKeyword(hay, "person", "man", "woman", "child", "people", "portrait", "face", "family", "group", "smiling")) albums.add("People & Portraits")
        if (anyKeyword(hay, "car", "street", "city", "building", "bridge", "train", "airplane", "architecture")) albums.add("City & Travel")
        if (anyKeyword(hay, "document", "receipt", "text", "screen", "screenshot", "book", "page", "paper", "note")) albums.add("Documents & Notes")
        if (albums.isEmpty() && tags.isNotEmpty()) {
            albums.add(tags.first())
        }
        return albums.toList()
    }

    private fun anyKeyword(haystack: String, vararg words: String): Boolean =
        words.any { w -> haystack.contains(w) }

    private val CAPTION_STOPWORDS = setOf(
        "this", "that", "with", "from", "have", "there", "their", "about", "which",
        "image", "photo", "picture", "shows", "shown", "visible", "appears", "wearing",
        "standing", "sitting", "holding", "looking", "background", "foreground", "front",
        "behind", "next", "near", "some", "many", "very", "into", "onto", "over", "under",
        "around", "through", "while", "where", "being", "white", "black", "light", "dark"
    )
}
