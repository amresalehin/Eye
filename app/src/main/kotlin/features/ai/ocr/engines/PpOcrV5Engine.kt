package com.amresalehin.emre.ai.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import com.amresalehin.emre.people.engine.FaceImageDecoder
import java.io.File
import java.nio.FloatBuffer
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device 3-stage PP-OCRv5 Mobile engine powered by ONNX Runtime:
 *   1. PP-OCRv5_mobile_det (DBNet text-line polygon detection)
 *   2. ch_ppocr_mobile_v2.0_cls (0° / 180° text-line orientation classification)
 *   3. PP-OCRv5_mobile_rec (script-specific CTC text recognition)
 *
 * CPU threading is capped to 2 intra-op / 1 inter-op threads to keep peak memory
 * and thermal load low on 4 GB RAM mobile devices.
 */
object PpOcrV5Engine {

    const val ENGINE_ID = "pp_ocrv5"
    const val MODEL_ID = "mobile_v5"

    private const val MAX_DET_SIDE = 960
    private const val DET_THRESH = 0.30f
    private const val DET_BOX_THRESH = 0.50f
    private const val DET_UNCLIP_RATIO = 1.50f
    private const val MIN_BOX_SIDE_PX = 4

    private const val CLS_HEIGHT = 48
    private const val CLS_WIDTH = 192
    private const val CLS_FLIP_THRESH = 0.90f

    private const val REC_HEIGHT = 48
    private const val REC_MIN_WIDTH = 32
    private const val REC_MAX_WIDTH = 1024

    private val DET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val DET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    private val sessionRwLock = ReentrantReadWriteLock()
    private val sessionLock = Any()
    @Volatile
    private var detSession: OrtSession? = null
    @Volatile
    private var clsSession: OrtSession? = null
    private val recSessions = ConcurrentHashMap<String, OrtSession>()
    private val dictionaries = ConcurrentHashMap<String, List<String>>()

    private class PpOcrScratch {
        var pixels = IntArray(0)
        var tensor = FloatArray(0)
        var visited = BooleanArray(0)
        var queue = IntArray(0)

        fun ensurePixels(size: Int): IntArray {
            if (pixels.size < size) pixels = IntArray(size)
            return pixels
        }

        fun ensureTensor(size: Int): FloatArray {
            if (tensor.size < size) tensor = FloatArray(size)
            return tensor
        }

        fun ensureBfs(size: Int): Pair<BooleanArray, IntArray> {
            if (visited.size < size) visited = BooleanArray(size) else visited.fill(false, 0, size)
            if (queue.size < size) queue = IntArray(size)
            return visited to queue
        }
    }

    private val ocrScratch = ThreadLocal<PpOcrScratch>()

    private fun acquireScratch(): PpOcrScratch =
        ocrScratch.get() ?: PpOcrScratch().also { ocrScratch.set(it) }

    private fun createSessionOptions(): OrtSession.SessionOptions =
        OrtSession.SessionOptions().apply {
            val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
            val threads = (cores / 2).coerceIn(2, 4)
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            runCatching { setMemoryPatternOptimization(true) }
            runCatching { setCPUArenaAllocator(true) }
            runCatching { addConfigEntry("session.intra_op.allow_spinning", "0") }
            runCatching { addXnnpack(mapOf("intra_op_num_threads" to threads.toString())) }
        }

    private fun getOrCreateDetSession(context: Context): OrtSession {
        detSession?.let { return it }
        synchronized(sessionLock) {
            detSession?.let { return it }
            val detFile = PpOcrV5ModelManager.detModelFile(context)
            require(detFile.isFile) { "PP-OCRv5 detector model is not installed." }
            val env = OrtEnvironment.getEnvironment()
            return createSessionOptions().use { opts ->
                env.createSession(detFile.absolutePath, opts).also { detSession = it }
            }
        }
    }

    private fun getOrCreateClsSession(context: Context): OrtSession? {
        clsSession?.let { return it }
        val clsFile = PpOcrV5ModelManager.clsModelFile(context)
        if (!clsFile.isFile) return null
        synchronized(sessionLock) {
            clsSession?.let { return it }
            if (!clsFile.isFile) return null
            val env = OrtEnvironment.getEnvironment()
            return runCatching {
                createSessionOptions().use { opts ->
                    env.createSession(clsFile.absolutePath, opts).also { clsSession = it }
                }
            }.getOrNull()
        }
    }

    private fun getOrCreateRecSession(context: Context, family: PpOcrV5ModelFamily): OrtSession {
        recSessions[family.code]?.let { return it }
        synchronized(sessionLock) {
            recSessions[family.code]?.let { return it }
            val recFile = PpOcrV5ModelManager.recModelFile(context, family)
            require(recFile.isFile) { "PP-OCRv5 recognizer ${family.modelName} is not installed." }
            val env = OrtEnvironment.getEnvironment()
            return createSessionOptions().use { opts ->
                env.createSession(recFile.absolutePath, opts).also { recSessions[family.code] = it }
            }
        }
    }

    private fun getOrLoadDictionary(context: Context, family: PpOcrV5ModelFamily): List<String> {
        dictionaries[family.code]?.let { return it }
        return synchronized(sessionLock) {
            dictionaries[family.code]?.let { return@synchronized it }
            val dictFile = PpOcrV5ModelManager.dictFile(context, family)
            require(dictFile.isFile) { "PP-OCRv5 character dictionary for ${family.modelName} is not installed." }
            val loaded = loadDictionary(dictFile)
            dictionaries[family.code] = loaded
            loaded
        }
    }

    internal fun loadDictionary(file: File): List<String> =
        file.readLines(Charsets.UTF_8)
            .map { it.trimEnd('\r', '\n') }
            .filter { it.isNotEmpty() }

    /**
     * Recognizes each selected official PP-OCRv5 language against one decoded bitmap.
     * Detection and orientation run once; recognition runs once per distinct official model
     * family, then the result is copied to each selected language as a separate cache entry.
     */
    fun recognizeResults(
        context: Context,
        uri: Uri,
        packCodes: Collection<String> = PpOcrV5ScriptPack.DEFAULT_SELECTION
    ): List<OcrLanguageResult> {
        val packs = PpOcrV5ScriptPack.resolveSelection(packCodes)
        val bitmap = try {
            decodeSoftwareBitmap(context, uri)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val message = error.localizedMessage ?: error.message ?: "Could not decode image."
            return packs.map { pack ->
                OcrLanguageResult(
                    languageCode = pack.code,
                    languageName = pack.title,
                    engine = ENGINE_ID,
                    status = OcrResultStatus.FAILED,
                    errorMessage = message,
                    modelId = MODEL_ID
                )
            }
        }
        return try {
            recognizeResults(context, bitmap, packs)
        } finally {
            bitmap.recycle()
        }
    }

    fun recognizeResults(
        context: Context,
        bitmap: Bitmap,
        packs: List<PpOcrV5ScriptPack>
    ): List<OcrLanguageResult> {
        val selectedLanguages = packs.distinctBy { it.code }
            .ifEmpty { PpOcrV5ScriptPack.resolveSelection(PpOcrV5ScriptPack.DEFAULT_SELECTION) }
        try {
            PpOcrV5ModelManager.prepareCoreAndPacks(context, selectedLanguages)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val message = error.localizedMessage ?: error.message ?: "Could not prepare PP-OCRv5 models."
            return selectedLanguages.map { language ->
                OcrLanguageResult(
                    languageCode = language.code,
                    languageName = language.title,
                    engine = ENGINE_ID,
                    status = OcrResultStatus.FAILED,
                    errorMessage = message,
                    modelId = MODEL_ID
                )
            }
        }

        val readLock = sessionRwLock.readLock()
        readLock.lock()
        try {
            val (edgeSideways, hasTextLike) = OcrOrientationHelper.analyzeEdgeStructure(bitmap)
            val (basePolygons, baseResults) = recognizeSingleOrientation(context, bitmap, selectedLanguages, hasTextLike)
            val verticalCount = basePolygons.count { poly ->
                val w = (poly.maxOf { it.x } - poly.minOf { it.x }) * bitmap.width
                val h = (poly.maxOf { it.y } - poly.minOf { it.y }) * bitmap.height
                h > w * 1.25f
            }
            val mostlyVerticalPolygons = basePolygons.isNotEmpty() && verticalCount * 2 > basePolygons.size
            val likelySideways = mostlyVerticalPolygons || edgeSideways

            // Fast exit on genuinely textless photos: if 0° DBNet found zero polygons and the image
            // lacks high-contrast text-like edge structure, skip 3 expensive rotated full-image passes.
            if (basePolygons.isEmpty() && !hasTextLike && !likelySideways) {
                return baseResults
            }
            if (!mostlyVerticalPolygons && !OcrOrientationHelper.needsOrientationFallback(baseResults, likelySideways)) {
                return baseResults
            }

            val baseScore = OcrOrientationHelper.scoreOrientationResults(baseResults)
            var bestResults = baseResults
            var bestScore = baseScore
            var bestDegrees = 0

            for (deg in OcrOrientationHelper.prioritizeCandidateRotations(likelySideways)) {
                val rotated = OcrOrientationHelper.rotateClockwise(bitmap, deg)
                val (_, candidateResults) = try {
                    recognizeSingleOrientation(context, rotated, selectedLanguages, hasTextLike)
                } finally {
                    if (rotated !== bitmap && !rotated.isRecycled) rotated.recycle()
                }
                val candidateScore = OcrOrientationHelper.scoreOrientationResults(candidateResults)
                // If 0° had mostly vertical lines (sideways page), a 90°/270° pass with comparable or better
                // score also fixes reading order and short rotated words.
                val wins = if (mostlyVerticalPolygons && (deg == 90 || deg == 270)) {
                    candidateScore > bestScore && candidateScore >= baseScore * 0.92f && candidateScore > 0.5f
                } else {
                    candidateScore > bestScore && OcrOrientationHelper.isBetterOrientation(candidateScore, baseScore)
                }
                if (wins) {
                    bestScore = candidateScore
                    bestResults = candidateResults
                    bestDegrees = deg
                    if (candidateScore >= OcrOrientationHelper.STRONG_ORIENTATION_SCORE) break
                }
            }

            return if (bestDegrees != 0) {
                OcrOrientationHelper.unrotateResults(bestResults, bestDegrees)
            } else {
                bestResults
            }
        } finally {
            readLock.unlock()
        }
    }

    private fun recognizeSingleOrientation(
        context: Context,
        bitmap: Bitmap,
        selectedLanguages: List<PpOcrV5ScriptPack>,
        hasTextLike: Boolean = true
    ): Pair<List<List<OcrPoint>>, List<OcrLanguageResult>> {
        val detectedPolygons = try {
            detectTextPolygons(context, bitmap, hasTextLike)
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            val message = error.localizedMessage ?: error.message ?: "PP-OCRv5 detection failed."
            return emptyList<List<OcrPoint>>() to selectedLanguages.map { language ->
                OcrLanguageResult(
                    languageCode = language.code,
                    languageName = language.title,
                    engine = ENGINE_ID,
                    status = OcrResultStatus.FAILED,
                    errorMessage = message,
                    modelId = MODEL_ID
                )
            }
        }

        if (detectedPolygons.isEmpty()) {
            return emptyList<List<OcrPoint>>() to selectedLanguages.map { language ->
                OcrLanguageResult(
                    languageCode = language.code,
                    languageName = language.title,
                    engine = ENGINE_ID,
                    status = OcrResultStatus.EMPTY,
                    text = "",
                    modelId = MODEL_ID
                )
            }
        }

        val cls = getOrCreateClsSession(context)
            val orientedCrops = ArrayList<Pair<List<OcrPoint>, Bitmap>>(detectedPolygons.size)
            try {
                val rawPrepared = ArrayList<Pair<List<OcrPoint>, Bitmap>>(detectedPolygons.size)
                for (polygon in detectedPolygons) {
                    val rawCrop = cropPolygonRegion(bitmap, polygon) ?: continue
                    val crop = if (rawCrop.height > rawCrop.width * 1.5f) {
                        val matrix = Matrix().apply { postRotate(90f) }
                        Bitmap.createBitmap(rawCrop, 0, 0, rawCrop.width, rawCrop.height, matrix, true)
                            .also { if (it !== rawCrop) rawCrop.recycle() }
                    } else {
                        rawCrop
                    }
                    rawPrepared.add(polygon to crop)
                }
                val flips = if (cls != null && rawPrepared.isNotEmpty()) {
                    shouldFlip180Batch(cls, rawPrepared.map { it.second })
                } else {
                    BooleanArray(rawPrepared.size)
                }
                for (i in rawPrepared.indices) {
                    val (polygon, crop) = rawPrepared[i]
                    val uprightCrop = if (flips[i]) {
                        rotateBitmap180(crop).also { crop.recycle() }
                    } else {
                        crop
                    }
                    orientedCrops.add(polygon to uprightCrop)
                }

                // A language is a distinct user selection/result, but PaddleOCR explicitly assigns
                // several languages to the same recognition model. Run each family only once.
                val distinctFamilies = selectedLanguages.map { it.modelFamily }.distinct()
                val familyCropOutputs = LinkedHashMap<PpOcrV5ModelFamily, List<OcrTextBox?>>()
                val familyFailures = LinkedHashMap<PpOcrV5ModelFamily, OcrLanguageResult>()

                for (family in distinctFamilies) {
                    try {
                        val recSession = getOrCreateRecSession(context, family)
                        val dict = getOrLoadDictionary(context, family)
                        val recognized = recognizeLinesBatch(recSession, dict, orientedCrops.map { it.second })
                        val perCropBoxes = ArrayList<OcrTextBox?>(orientedCrops.size)
                        for (i in orientedCrops.indices) {
                            val (lineText, confidence) = recognized[i]
                            val box = if (lineText.isNotBlank()) {
                                OcrTextBox(text = lineText, points = orientedCrops[i].first, confidence = confidence)
                            } else {
                                null
                            }
                            perCropBoxes.add(box)
                        }
                        familyCropOutputs[family] = perCropBoxes
                    } catch (error: Exception) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        familyFailures[family] = OcrLanguageResult(
                            languageCode = family.code,
                            languageName = family.modelName,
                            engine = ENGINE_ID,
                            status = OcrResultStatus.FAILED,
                            errorMessage = error.localizedMessage ?: error.message ?: "PP-OCRv5 recognition failed.",
                            modelId = MODEL_ID
                        )
                    }
                }

                // When multiple distinct script families run on the same detected polygons,
                // award each line polygon to the single family with the highest script-aware
                // quality score so foreign-script gibberish is excluded from losing families.
                val winningBoxesByFamily = LinkedHashMap<PpOcrV5ModelFamily, MutableList<OcrTextBox>>()
                for (family in familyCropOutputs.keys) {
                    winningBoxesByFamily[family] = ArrayList()
                }
                if (familyCropOutputs.size <= 1) {
                    for ((family, perCrop) in familyCropOutputs) {
                        perCrop.filterNotNull().forEach { winningBoxesByFamily.getValue(family).add(it) }
                    }
                } else {
                    for (cropIdx in orientedCrops.indices) {
                        var bestFamily: PpOcrV5ModelFamily? = null
                        var bestBox: OcrTextBox? = null
                        var bestScore = -1f
                        for ((family, perCrop) in familyCropOutputs) {
                            val candidate = perCrop.getOrNull(cropIdx) ?: continue
                            val score = OcrMultilingualMerger.scriptQualityScore(
                                text = candidate.text,
                                languageCode = family.code,
                                confidence = candidate.confidence
                            )
                            if (score > bestScore || (score == bestScore && (bestBox == null || candidate.confidence > bestBox.confidence))) {
                                bestScore = score
                                bestFamily = family
                                bestBox = candidate
                            }
                        }
                        if (bestFamily != null && bestBox != null) {
                            winningBoxesByFamily.getValue(bestFamily).add(bestBox)
                        }
                    }
                }

                val familyResults = LinkedHashMap<PpOcrV5ModelFamily, OcrLanguageResult>()
                for (family in distinctFamilies) {
                    val failure = familyFailures[family]
                    if (failure != null) {
                        familyResults[family] = failure
                    } else {
                        val boxes = winningBoxesByFamily[family].orEmpty()
                        val fullText = boxes.joinToString("\n") { it.text }.trim()
                        familyResults[family] = OcrLanguageResult(
                            languageCode = family.code,
                            languageName = family.modelName,
                            engine = ENGINE_ID,
                            status = if (fullText.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                            text = fullText,
                            modelId = MODEL_ID,
                            boxes = boxes
                        )
                    }
                }

                // Preserve one cacheable, independently selectable result for every official language.
                return detectedPolygons to selectedLanguages.map { language ->
                    familyResults.getValue(language.modelFamily).copy(
                        languageCode = language.code,
                        languageName = language.title
                    )
                }
            } finally {
                orientedCrops.forEach { (_, bmp) -> bmp.recycle() }
            }
    }

    private fun detectTextPolygons(
        context: Context,
        bitmap: Bitmap,
        hasTextLike: Boolean = true
    ): List<List<OcrPoint>> {
        val session = getOrCreateDetSession(context)
        val env = OrtEnvironment.getEnvironment()
        val fullPass = runSingleDetPass(session, env, bitmap)

        val longSide = max(bitmap.width, bitmap.height)
        val shortSide = max(1, min(bitmap.width, bitmap.height))
        val extremeAspect = longSide.toFloat() / shortSide.toFloat() >= 2.2f
        // Skip multi-tile DBNet passes when the full-frame pass found zero polygons on a normal
        // aspect-ratio photo that lacks sharp text-like edges.
        if (fullPass.isEmpty() && !extremeAspect && !hasTextLike) {
            return fullPass
        }

        // Multi-scale tiled detection (uncapped): catches tiny/fine-print text on high-res photos
        // and long scrolling screenshots while fullPass keeps giant headlines intact.
        val tiles = OcrOrientationHelper.computeAdaptiveTiles(
            width = bitmap.width,
            height = bitmap.height,
            minTriggerSide = 1280,
            maxTileSide = MAX_DET_SIDE,
            overlapRatio = 0.16f,
            maxTiles = Int.MAX_VALUE
        )
        if (tiles.isEmpty()) return fullPass

        val combined = ArrayList<List<OcrPoint>>(fullPass.size + tiles.size * 8)
        combined.addAll(fullPass)
        for (tile in tiles) {
            if (tile.width < 16 || tile.height < 16) continue
            val crop = runCatching {
                Bitmap.createBitmap(bitmap, tile.left, tile.top, tile.width, tile.height)
            }.getOrNull() ?: continue
            val tilePolygons = try {
                runSingleDetPass(session, env, crop)
            } finally {
                if (crop !== bitmap && !crop.isRecycled) crop.recycle()
            }
            for (poly in tilePolygons) {
                combined.add(OcrOrientationHelper.mapTilePolygonToFull(poly, tile, bitmap.width, bitmap.height))
            }
        }
        return sortPolygonsReadingOrder(OcrOrientationHelper.deduplicatePolygons(combined))
    }

    private fun runSingleDetPass(
        session: OrtSession,
        env: OrtEnvironment,
        bitmap: Bitmap
    ): List<List<OcrPoint>> {
        val (targetW, targetH) = computeDetInputSize(bitmap.width, bitmap.height)
        val scaled = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        val scratch = acquireScratch()
        val totalElems = 3 * targetW * targetH
        val inputData = scratch.ensureTensor(totalElems)
        try {
            bitmapToNormalizedNchwInto(scaled, DET_MEAN, DET_STD, inputData, 0, scratch)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }

        val inputName = session.inputNames.first()
        val shape = longArrayOf(1L, 3L, targetH.toLong(), targetW.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData, 0, totalElems), shape).use { inputTensor ->
            session.run(Collections.singletonMap(inputName, inputTensor)).use { result ->
                val probMap = extractProbMap2D(result[0].value, targetH, targetW)
                return extractBoxesFromProbMap(
                    probMap = probMap,
                    mapHeight = targetH,
                    mapWidth = targetW,
                    thresh = DET_THRESH,
                    boxThresh = DET_BOX_THRESH,
                    unclipRatio = DET_UNCLIP_RATIO
                )
            }
        }
    }

    private fun resolveInputHW(session: OrtSession, defaultH: Int, defaultW: Int?): Pair<Int, Int?> {
        val shape = (session.inputInfo.values.firstOrNull()?.info as? TensorInfo)?.shape
        if (shape != null && shape.size >= 4) {
            val h = shape[2].takeIf { it > 0L }?.toInt() ?: defaultH
            val w = shape[3].takeIf { it > 0L }?.toInt() ?: defaultW
            return h to w
        }
        return defaultH to defaultW
    }

    private fun shouldFlip180Batch(clsSession: OrtSession, crops: List<Bitmap>): BooleanArray {
        val outFlags = BooleanArray(crops.size)
        if (crops.isEmpty()) return outFlags
        if (crops.size == 1) {
            outFlags[0] = shouldFlip180(clsSession, crops[0])
            return outFlags
        }
        val env = OrtEnvironment.getEnvironment()
        val (clsH, resolvedClsW) = resolveInputHW(clsSession, CLS_HEIGHT, CLS_WIDTH)
        val clsW = resolvedClsW ?: CLS_WIDTH
        val perElems = 3 * clsH * clsW
        val inputName = clsSession.inputNames.first()
        val scratch = acquireScratch()
        val batchChunkSize = 16
        var offset = 0
        while (offset < crops.size) {
            val end = min(offset + batchChunkSize, crops.size)
            val count = end - offset
            val totalElems = count * perElems
            val batchBuf = scratch.ensureTensor(totalElems)
            for (b in 0 until count) {
                val crop = crops[offset + b]
                val scaled = Bitmap.createScaledBitmap(crop, clsW, clsH, true)
                try {
                    bitmapToHalfNormNchwInto(scaled, batchBuf, b * perElems, clsW, scratch)
                } finally {
                    if (scaled !== crop) scaled.recycle()
                }
            }
            val shape = longArrayOf(count.toLong(), 3L, clsH.toLong(), clsW.toLong())
            val ok = runCatching {
                OnnxTensor.createTensor(env, FloatBuffer.wrap(batchBuf, 0, totalElems), shape).use { tensor ->
                    clsSession.run(Collections.singletonMap(inputName, tensor)).use { out ->
                        val raw = out[0].value as? Array<*> ?: return@runCatching false
                        if (raw.size != count) return@runCatching false
                        for (b in 0 until count) {
                            val probs = raw[b] as? FloatArray
                            outFlags[offset + b] = probs != null && probs.size >= 2 && probs[1] > probs[0] && probs[1] >= CLS_FLIP_THRESH
                        }
                        true
                    }
                }
            }.getOrDefault(false)
            if (!ok) {
                for (b in 0 until count) {
                    outFlags[offset + b] = shouldFlip180(clsSession, crops[offset + b])
                }
            }
            offset = end
        }
        return outFlags
    }

    private fun shouldFlip180(clsSession: OrtSession, crop: Bitmap): Boolean {
        val env = OrtEnvironment.getEnvironment()
        val (clsH, resolvedClsW) = resolveInputHW(clsSession, CLS_HEIGHT, CLS_WIDTH)
        val clsW = resolvedClsW ?: CLS_WIDTH
        val scaled = Bitmap.createScaledBitmap(crop, clsW, clsH, true)
        val scratch = acquireScratch()
        val totalElems = 3 * clsH * clsW
        val inputData = scratch.ensureTensor(totalElems)
        try {
            bitmapToHalfNormNchwInto(scaled, inputData, 0, clsW, scratch)
        } finally {
            if (scaled !== crop) scaled.recycle()
        }
        val inputName = clsSession.inputNames.first()
        val shape = longArrayOf(1L, 3L, clsH.toLong(), clsW.toLong())
        return runCatching {
            OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData, 0, totalElems), shape).use { tensor ->
                clsSession.run(Collections.singletonMap(inputName, tensor)).use { out ->
                    val raw = out[0].value
                    val probs = when (raw) {
                        is Array<*> -> (raw.firstOrNull() as? FloatArray)
                        is FloatArray -> raw
                        else -> null
                    }
                    probs != null && probs.size >= 2 && probs[1] > probs[0] && probs[1] >= CLS_FLIP_THRESH
                }
            }
        }.getOrDefault(false)
    }

    /**
     * Width-sorted batched CTC line recognition: groups similar-width crops into micro-batches
     * of 8 to minimize zero-padding waste and ONNX dispatch overhead, with automatic single-crop
     * fallback if a model rejects dynamic batch size.
     */
    private fun recognizeLinesBatch(
        recSession: OrtSession,
        dict: List<String>,
        crops: List<Bitmap>
    ): List<Pair<String, Float>> {
        if (crops.isEmpty()) return emptyList()
        if (crops.size == 1) return listOf(recognizeLine(recSession, dict, crops[0]))

        val env = OrtEnvironment.getEnvironment()
        val (recH, fixedRecW) = resolveInputHW(recSession, REC_HEIGHT, null)
        val inputName = recSession.inputNames.first()
        val results = Array<Pair<String, Float>>(crops.size) { "" to 0f }

        // Sort indices by target width so each micro-batch has minimal right-padding overhead.
        val indexedWidths = crops.indices.map { idx ->
            val crop = crops[idx]
            val aspect = crop.width.toFloat() / max(1, crop.height).toFloat()
            val targetW = fixedRecW ?: (recH * aspect).roundToInt().coerceIn(REC_MIN_WIDTH, REC_MAX_WIDTH)
            idx to targetW
        }.sortedBy { it.second }

        val scratch = acquireScratch()
        val batchChunkSize = 8
        var pos = 0
        while (pos < indexedWidths.size) {
            val end = min(pos + batchChunkSize, indexedWidths.size)
            val count = end - pos
            if (count == 1) {
                val origIdx = indexedWidths[pos].first
                results[origIdx] = recognizeLine(recSession, dict, crops[origIdx])
                pos = end
                continue
            }
            val maxW = indexedWidths[end - 1].second
            val perElems = 3 * recH * maxW
            val totalElems = count * perElems
            val batchBuf = scratch.ensureTensor(totalElems)
            // Zero-fill padding regions (0.0 corresponds to mid-gray in [-1, 1] half-norm space).
            batchBuf.fill(0f, 0, totalElems)

            for (b in 0 until count) {
                val (origIdx, targetW) = indexedWidths[pos + b]
                val crop = crops[origIdx]
                val scaled = Bitmap.createScaledBitmap(crop, targetW, recH, true)
                try {
                    bitmapToHalfNormNchwInto(scaled, batchBuf, b * perElems, maxW, scratch)
                } finally {
                    if (scaled !== crop) scaled.recycle()
                }
            }

            val shape = longArrayOf(count.toLong(), 3L, recH.toLong(), maxW.toLong())
            val batchOk = runCatching {
                OnnxTensor.createTensor(env, FloatBuffer.wrap(batchBuf, 0, totalElems), shape).use { tensor ->
                    recSession.run(Collections.singletonMap(inputName, tensor)).use { out ->
                        val rawBatch = out[0].value as? Array<*> ?: return@runCatching false
                        if (rawBatch.size != count) return@runCatching false
                        for (b in 0 until count) {
                            val seq = rawBatch[b] as? Array<*> ?: continue
                            val logits = Array(seq.size) { t -> (seq[t] as? FloatArray) ?: FloatArray(0) }
                            val origIdx = indexedWidths[pos + b].first
                            results[origIdx] = ctcGreedyDecode(logits, dict)
                        }
                        true
                    }
                }
            }.getOrDefault(false)

            if (!batchOk) {
                for (b in 0 until count) {
                    val origIdx = indexedWidths[pos + b].first
                    results[origIdx] = recognizeLine(recSession, dict, crops[origIdx])
                }
            }
            pos = end
        }
        return results.toList()
    }

    private fun recognizeLine(
        recSession: OrtSession,
        dict: List<String>,
        crop: Bitmap
    ): Pair<String, Float> {
        val env = OrtEnvironment.getEnvironment()
        val (recH, fixedRecW) = resolveInputHW(recSession, REC_HEIGHT, null)
        val aspect = crop.width.toFloat() / max(1, crop.height).toFloat()
        val targetW = fixedRecW ?: (recH * aspect).roundToInt().coerceIn(REC_MIN_WIDTH, REC_MAX_WIDTH)
        val scaled = Bitmap.createScaledBitmap(crop, targetW, recH, true)
        val scratch = acquireScratch()
        val totalElems = 3 * recH * targetW
        val inputData = scratch.ensureTensor(totalElems)
        try {
            bitmapToHalfNormNchwInto(scaled, inputData, 0, targetW, scratch)
        } finally {
            if (scaled !== crop) scaled.recycle()
        }
        val inputName = recSession.inputNames.first()
        val shape = longArrayOf(1L, 3L, recH.toLong(), targetW.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData, 0, totalElems), shape).use { tensor ->
            recSession.run(Collections.singletonMap(inputName, tensor)).use { out ->
                val logits = extractRecLogits(out[0].value)
                return ctcGreedyDecode(logits, dict)
            }
        }
    }

    /**
     * Pure-Kotlin CTC greedy decoder for `[T, C]` recognition probabilities/logits.
     * Index 0 is the CTC blank token; indices `1..dict.size` map to `dict[index - 1]`.
     */
    internal fun ctcGreedyDecode(
        timeSteps: Array<FloatArray>,
        dictionary: List<String>
    ): Pair<String, Float> {
        if (timeSteps.isEmpty() || dictionary.isEmpty()) return "" to 0f
        val sb = StringBuilder()
        var lastIndex = -1
        var confSum = 0f
        var charCount = 0

        // Detect once per matrix whether rows are already softmax probabilities (all in [0, 1] with sum ~ 1)
        // or raw unnormalized logits, so logits landing inside [0, 1] are still converted via softmax.
        val isProbabilityMatrix = timeSteps.firstOrNull { it.isNotEmpty() }?.let { firstRow ->
            var sum = 0f
            var allInUnitRange = true
            for (v in firstRow) {
                if (!v.isFinite() || v < -1e-4f || v > 1.0001f) {
                    allInUnitRange = false
                    break
                }
                sum += v
            }
            allInUnitRange && sum in 0.85f..1.15f
        } ?: false

        for (step in timeSteps) {
            if (step.isEmpty()) continue
            var bestIdx = 0
            var bestVal = step[0]
            for (c in 1 until step.size) {
                if (step[c] > bestVal) {
                    bestVal = step[c]
                    bestIdx = c
                }
            }
            if (bestIdx != 0 && bestIdx != lastIndex) {
                val dictIdx = bestIdx - 1
                val token = when {
                    dictIdx in dictionary.indices -> dictionary[dictIdx]
                    dictIdx == dictionary.size && step.size == dictionary.size + 2 -> " "
                    else -> null
                }
                if (token != null) {
                    sb.append(token)
                    val prob = if (isProbabilityMatrix) bestVal else softmaxMaxProb(step, bestVal)
                    confSum += prob
                    charCount++
                }
            }
            lastIndex = bestIdx
        }
        val avgConf = if (charCount > 0) (confSum / charCount).coerceIn(0f, 1f) else 0f
        return sb.toString().trim() to avgConf
    }

    private fun softmaxMaxProb(logits: FloatArray, maxVal: Float): Float {
        var sumExp = 0.0
        for (v in logits) {
            sumExp += exp((v - maxVal).toDouble())
        }
        return if (sumExp > 0.0) (1.0 / sumExp).toFloat().coerceIn(0f, 1f) else 1f
    }

    /**
     * Pure-Kotlin DBNet probability map post-processor:
     * finds connected text components above [thresh], scores them against [boxThresh],
     * expands them slightly by [unclipRatio], normalizes vertices to [0f, 1f],
     * and sorts them into natural top-to-bottom, left-to-right reading order.
     */
    internal fun extractBoxesFromProbMap(
        probMap: FloatArray,
        mapHeight: Int,
        mapWidth: Int,
        thresh: Float = DET_THRESH,
        boxThresh: Float = DET_BOX_THRESH,
        unclipRatio: Float = DET_UNCLIP_RATIO
    ): List<List<OcrPoint>> {
        if (mapWidth <= 0 || mapHeight <= 0 || probMap.size < mapWidth * mapHeight) return emptyList()
        val (visited, queue) = acquireScratch().ensureBfs(mapWidth * mapHeight)
        val rawBoxes = ArrayList<List<OcrPoint>>()

        for (y in 0 until mapHeight) {
            val rowOffset = y * mapWidth
            for (x in 0 until mapWidth) {
                val startIdx = rowOffset + x
                if (visited[startIdx] || probMap[startIdx] <= thresh) continue

                var head = 0
                var tail = 0
                queue[tail++] = startIdx
                visited[startIdx] = true

                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var scoreSum = 0f
                var pixelCount = 0

                while (head < tail) {
                    val idx = queue[head++]
                    val cy = idx / mapWidth
                    val cx = idx - cy * mapWidth
                    scoreSum += probMap[idx]
                    pixelCount++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy

                    // 4-connected neighbors
                    if (cx > 0) {
                        val n = idx - 1
                        if (!visited[n] && probMap[n] > thresh) {
                            visited[n] = true
                            queue[tail++] = n
                        }
                    }
                    if (cx + 1 < mapWidth) {
                        val n = idx + 1
                        if (!visited[n] && probMap[n] > thresh) {
                            visited[n] = true
                            queue[tail++] = n
                        }
                    }
                    if (cy > 0) {
                        val n = idx - mapWidth
                        if (!visited[n] && probMap[n] > thresh) {
                            visited[n] = true
                            queue[tail++] = n
                        }
                    }
                    if (cy + 1 < mapHeight) {
                        val n = idx + mapWidth
                        if (!visited[n] && probMap[n] > thresh) {
                            visited[n] = true
                            queue[tail++] = n
                        }
                    }
                }

                val boxW = maxX - minX + 1
                val boxH = maxY - minY + 1
                if (boxW < MIN_BOX_SIDE_PX || boxH < MIN_BOX_SIDE_PX) continue
                val meanScore = scoreSum / max(1, pixelCount)
                if (meanScore < boxThresh) continue

                // Compute oriented quadrilateral for tilted text lines (or crisp axis-aligned quad)
                // using the exact component pixels already recorded in queue[0 until tail].
                val quad = OcrOrientationHelper.computeOrientedQuadFromIndices(
                    pixelIndices = queue,
                    count = tail,
                    minX = minX,
                    maxX = maxX,
                    minY = minY,
                    maxY = maxY,
                    mapWidth = mapWidth,
                    mapHeight = mapHeight,
                    unclipRatio = unclipRatio
                ) ?: continue
                rawBoxes.add(quad)
            }
        }
        return sortPolygonsReadingOrder(rawBoxes)
    }

    private data class BoxMetric(
        val polygon: List<OcrPoint>,
        val top: Float,
        val left: Float,
        val height: Float
    )

    internal fun sortPolygonsReadingOrder(polygons: List<List<OcrPoint>>): List<List<OcrPoint>> {
        if (polygons.size <= 1) return polygons
        val metrics = polygons.map { poly ->
            val top = poly.minOf { it.y }
            val bottom = poly.maxOf { it.y }
            BoxMetric(
                polygon = poly,
                top = top,
                left = poly.minOf { it.x },
                height = (bottom - top).coerceAtLeast(0.005f)
            )
        }.sortedWith(compareBy<BoxMetric> { it.top }.thenBy { it.left })

        // Deterministic line clustering avoids non-transitive TimSort comparator crashes on dense pages.
        val lines = ArrayList<MutableList<BoxMetric>>()
        for (item in metrics) {
            val currentLine = lines.lastOrNull()
            if (currentLine == null) {
                lines.add(mutableListOf(item))
            } else {
                val anchor = currentLine.first()
                val lineTolerance = min(anchor.height, item.height) * 0.5f
                if (kotlin.math.abs(item.top - anchor.top) <= lineTolerance) {
                    currentLine.add(item)
                } else {
                    lines.add(mutableListOf(item))
                }
            }
        }

        val ordered = ArrayList<List<OcrPoint>>(polygons.size)
        for (line in lines) {
            line.sortWith(compareBy<BoxMetric> { it.left }.thenBy { it.top })
            for (item in line) {
                ordered.add(item.polygon)
            }
        }
        return ordered
    }

    internal fun computeDetInputSize(width: Int, height: Int): Pair<Int, Int> {
        val safeW = max(32, width)
        val safeH = max(32, height)
        val scale = if (max(safeW, safeH) > MAX_DET_SIDE) {
            MAX_DET_SIDE.toFloat() / max(safeW, safeH).toFloat()
        } else {
            1f
        }
        val resizedW = max(32, ((safeW * scale) / 32f).roundToInt() * 32)
        val resizedH = max(32, ((safeH * scale) / 32f).roundToInt() * 32)
        return resizedW to resizedH
    }

    private fun cropPolygonRegion(bitmap: Bitmap, polygon: List<OcrPoint>): Bitmap? {
        val w = bitmap.width
        val h = bitmap.height
        if (polygon.size == 4) {
            val x0 = polygon[0].x * w
            val y0 = polygon[0].y * h
            val x1 = polygon[1].x * w
            val y1 = polygon[1].y * h
            val x2 = polygon[2].x * w
            val y2 = polygon[2].y * h
            val x3 = polygon[3].x * w
            val y3 = polygon[3].y * h
            val isTilted = abs(y1 - y0) > 2f && abs(x1 - x0) > 2f
            if (isTilted) {
                val topW = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble())
                val bottomW = hypot((x2 - x3).toDouble(), (y2 - y3).toDouble())
                val leftH = hypot((x3 - x0).toDouble(), (y3 - y0).toDouble())
                val rightH = hypot((x2 - x1).toDouble(), (y2 - y1).toDouble())
                val targetW = max(topW, bottomW).roundToInt().coerceIn(2, max(w, h) * 2)
                val targetH = max(leftH, rightH).roundToInt().coerceIn(2, max(w, h) * 2)
                val warped = runCatching {
                    val src = floatArrayOf(x0, y0, x1, y1, x2, y2, x3, y3)
                    val dst = floatArrayOf(
                        0f, 0f,
                        targetW.toFloat(), 0f,
                        targetW.toFloat(), targetH.toFloat(),
                        0f, targetH.toFloat()
                    )
                    val matrix = Matrix()
                    if (!matrix.setPolyToPoly(src, 0, dst, 0, 4)) return@runCatching null
                    val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(out)
                    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                    canvas.drawBitmap(bitmap, matrix, paint)
                    out
                }.getOrNull()
                if (warped != null) return warped
            }
        }
        val left = (polygon.minOf { it.x } * w).toInt().coerceIn(0, w - 1)
        val top = (polygon.minOf { it.y } * h).toInt().coerceIn(0, h - 1)
        val right = (polygon.maxOf { it.x } * w).roundToInt().coerceIn(left + 1, w)
        val bottom = (polygon.maxOf { it.y } * h).roundToInt().coerceIn(top + 1, h)
        val cropW = right - left
        val cropH = bottom - top
        if (cropW < 2 || cropH < 2) return null
        return runCatching { Bitmap.createBitmap(bitmap, left, top, cropW, cropH) }.getOrNull()
    }

    private fun rotateBitmap180(source: Bitmap): Bitmap {
        val matrix = Matrix().apply { postRotate(180f) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun bitmapToNormalizedNchwInto(
        bitmap: Bitmap,
        mean: FloatArray,
        std: FloatArray,
        output: FloatArray,
        outputOffset: Int,
        scratch: PpOcrScratch
    ) {
        val w = bitmap.width
        val h = bitmap.height
        val planeSize = w * h
        val pixels = scratch.ensurePixels(planeSize)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val invStdB = 1f / (255f * std[2])
        val invStdG = 1f / (255f * std[1])
        val invStdR = 1f / (255f * std[0])
        val biasB = -mean[2] / std[2]
        val biasG = -mean[1] / std[1]
        val biasR = -mean[0] / std[0]
        val gOffset = outputOffset + planeSize
        val rOffset = outputOffset + 2 * planeSize
        // Standard PaddleOCR ONNX exports expect BGR channel order while DET_MEAN/DET_STD are RGB [R, G, B].
        for (i in 0 until planeSize) {
            val px = pixels[i]
            output[outputOffset + i] = (px and 0xFF) * invStdB + biasB
            output[gOffset + i] = ((px shr 8) and 0xFF) * invStdG + biasG
            output[rOffset + i] = ((px shr 16) and 0xFF) * invStdR + biasR
        }
    }

    private fun bitmapToHalfNormNchwInto(
        bitmap: Bitmap,
        output: FloatArray,
        outputOffset: Int,
        strideW: Int,
        scratch: PpOcrScratch
    ) {
        val w = bitmap.width
        val h = bitmap.height
        val pixelCount = w * h
        val pixels = scratch.ensurePixels(pixelCount)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val planeSize = strideW * h
        val gOffset = outputOffset + planeSize
        val rOffset = outputOffset + 2 * planeSize
        val scale = 2f / 255f
        if (w == strideW) {
            for (i in 0 until pixelCount) {
                val px = pixels[i]
                output[outputOffset + i] = (px and 0xFF) * scale - 1f
                output[gOffset + i] = ((px shr 8) and 0xFF) * scale - 1f
                output[rOffset + i] = ((px shr 16) and 0xFF) * scale - 1f
            }
        } else {
            for (y in 0 until h) {
                val srcRow = y * w
                val dstRow = y * strideW
                for (x in 0 until w) {
                    val px = pixels[srcRow + x]
                    val dstIdx = dstRow + x
                    output[outputOffset + dstIdx] = (px and 0xFF) * scale - 1f
                    output[gOffset + dstIdx] = ((px shr 8) and 0xFF) * scale - 1f
                    output[rOffset + dstIdx] = ((px shr 16) and 0xFF) * scale - 1f
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractProbMap2D(raw: Any?, height: Int, width: Int): FloatArray {
        val out = FloatArray(height * width)
        when (raw) {
            is Array<*> -> {
                val batch0 = raw.firstOrNull() as? Array<*> ?: return out
                val rows = if (batch0.firstOrNull() is FloatArray) {
                    batch0
                } else {
                    batch0.firstOrNull() as? Array<*> ?: return out
                }
                for (y in 0 until min(height, rows.size)) {
                    val row = rows[y] as? FloatArray ?: continue
                    System.arraycopy(row, 0, out, y * width, min(width, row.size))
                }
            }
            is FloatArray -> System.arraycopy(raw, 0, out, 0, min(out.size, raw.size))
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractRecLogits(raw: Any?): Array<FloatArray> {
        return when (raw) {
            is Array<*> -> {
                val batch0 = raw.firstOrNull() as? Array<*> ?: return emptyArray()
                Array(batch0.size) { t -> (batch0[t] as? FloatArray) ?: FloatArray(0) }
            }
            else -> emptyArray()
        }
    }

    internal fun decodeSoftwareBitmap(context: Context, uri: Uri): Bitmap {
        val decoded = FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = 2200, exactScale = true)
            ?: error("Could not decode image at URI: $uri")
        val oriented = decoded.bitmap
        return if (oriented.config != Bitmap.Config.ARGB_8888) {
            val copy = oriented.copy(Bitmap.Config.ARGB_8888, false)
                ?: run {
                    oriented.recycle()
                    error("Could not convert image to ARGB_8888 for PP-OCRv5.")
                }
            oriented.recycle()
            copy
        } else {
            oriented
        }
    }

    internal fun invalidatePack(packCode: String) {
        val writeLock = sessionRwLock.writeLock()
        writeLock.lock()
        try {
            runCatching { recSessions.remove(packCode)?.close() }
            dictionaries.remove(packCode)
        } finally {
            writeLock.unlock()
        }
    }

    fun close() {
        val writeLock = sessionRwLock.writeLock()
        writeLock.lock()
        try {
            runCatching { detSession?.close() }
            detSession = null
            runCatching { clsSession?.close() }
            clsSession = null
            recSessions.values.forEach { runCatching { it.close() } }
            recSessions.clear()
            dictionaries.clear()
        } finally {
            writeLock.unlock()
        }
    }
}
