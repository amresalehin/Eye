package com.amresalehin.emregallery.intelligence.ocr.vlm

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis
import com.amresalehin.emregallery.intelligence.ask.CustomAiClient
import com.amresalehin.emregallery.core.catalog.MetadataNameNormalizer
import com.amresalehin.emregallery.core.preferences.AiConfig
import com.amresalehin.emregallery.core.preferences.AiProviderProfile
import com.amresalehin.emregallery.people.engine.FaceImageDecoder
import java.io.File
import kotlin.math.roundToInt

/**
 * Dedicated on-device VLM pipeline for **Description, Tagging, and Album Suggestion**
 * (completely separate from OCR) using general-vision GGUF models (e.g. LFM2.5-VL 450M)
 * over the shared `llama.cpp` (`LlamaCppBridge`) runtime.
 *
 * Uses a fast 640px image decode and a compact 320-token budget focused exclusively on
 * title, visual description, tags, and album suggestions—3–5× faster than high-res OCR
 * and without cross-task prompt interference.
 */
object LocalVlmVisionAnalyzer {

    const val ON_DEVICE_ENDPOINT_PREFIX = "ondevice://deepread/"
    private const val ON_DEVICE_PROVIDER_ID_PREFIX = "ondevice_deepread_"
    private const val ANALYSIS_IMAGE_MAX_DIM = 640
    private const val QA_IMAGE_MAX_DIM = 768
    private const val ANALYSIS_MAX_TOKENS = 16384
    private const val QA_MAX_TOKENS = 16384
    private const val DEFAULT_THREADS = 4

    fun isOnDeviceEndpoint(rawBaseUrl: String): Boolean =
        rawBaseUrl.trim().startsWith(ON_DEVICE_ENDPOINT_PREFIX, ignoreCase = true)

    fun endpointForModel(model: DeepReadModel): String =
        "$ON_DEVICE_ENDPOINT_PREFIX${model.id}"

    fun providerIdForModel(model: DeepReadModel): String =
        "$ON_DEVICE_PROVIDER_ID_PREFIX${model.id}"

    fun installedVisionProviderProfiles(context: Context): List<AiProviderProfile> =
        DeepReadModel.GENERAL_VISION_PRIORITY
            .filter { it.supportsGeneralVision && DeepReadModelManager.isModelInstalled(context, it) }
            .map { model ->
                AiProviderProfile(
                    id = providerIdForModel(model),
                    name = model.compactName,
                    baseUrl = endpointForModel(model),
                    apiKey = "",
                    modelId = model.id
                )
            }

    fun resolveModel(baseUrl: String, modelId: String): DeepReadModel {
        val trimmedUrl = baseUrl.trim()
        val idFromUrl = (
            if (trimmedUrl.startsWith(ON_DEVICE_ENDPOINT_PREFIX, ignoreCase = true)) {
                trimmedUrl.substring(ON_DEVICE_ENDPOINT_PREFIX.length)
            } else {
                trimmedUrl
            }
        )
            .substringBefore('/')
            .trim()
        val targetId = modelId.trim().ifBlank { idFromUrl }
        return DeepReadModel.entries.firstOrNull {
            it.id.equals(targetId, ignoreCase = true)
        } ?: DeepReadModel.GENERAL_VISION_PRIORITY.first()
    }

    fun analyzeImage(
        context: Context,
        mediaUri: String,
        config: AiConfig,
        prompt: String? = null,
        backend: DeepReadBackend = LlamaCppBridge
    ): AiMediaAnalysis {
        val model = resolveModel(config.baseUrl, config.modelId)
        require(model.supportsGeneralVision) {
            "${model.shortName} is an OCR-only model. Download LFM2.5-VL 450M for on-device tagging, descriptions, and album suggestions."
        }
        require(DeepReadModelManager.isModelInstalled(context, model)) {
            "${model.title} is not downloaded. Install it in AI & API Key Settings → Models."
        }
        if (model.isOnnxFlorence2) {
            val bitmap = decodeFastVisionBitmap(context, Uri.parse(mediaUri), QA_IMAGE_MAX_DIM)
                ?: error("Could not decode image for Florence-2 vision analysis.")
            return try {
                Florence2OnnxEngine.analyzeImage(context, mediaUri, bitmap, model)
            } finally {
                bitmap.recycle()
            }
        }
        require(backend.isAvailable()) {
            "On-device llama.cpp runtime is not bundled in this APK."
        }

        val modelPath = DeepReadModelManager.ggufFile(context, model).absolutePath
        val mmprojPath = DeepReadModelManager.mmprojFile(context, model).absolutePath
        val basePrompt = prompt?.takeIf { it.isNotBlank() }
            ?: CustomAiClient.shared.buildAnalysisPrompt(
                template = config.analysisPromptTemplate,
                outputRequirements = config.analysisOutputRequirements,
                includeMetadataContext = false,
                finalPromptOverride = config.analysisFinalPromptOverride
            )
        val effectivePrompt = if (prompt.isNullOrBlank() && config.analysisSystemPrompt.isNotBlank()) {
            "${config.analysisSystemPrompt.trim()}\n\n$basePrompt"
        } else {
            basePrompt
        }
        val rawResponse = runVisionPrompt(
            context = context,
            mediaUri = mediaUri,
            modelPath = modelPath,
            mmprojPath = mmprojPath,
            prompt = effectivePrompt,
            maxDimension = config.analysisImageMaxDimension.coerceIn(384, 4096),
            maxTokens = config.analysisMaxTokens.coerceAtLeast(128),
            backend = backend
        )
        return parseLocalVisionResponse(
            mediaUri = mediaUri,
            rawText = rawResponse,
            modelUsed = model.id
        )
    }

    fun askAboutImage(
        context: Context,
        mediaUri: String,
        question: String,
        config: AiConfig,
        backend: DeepReadBackend = LlamaCppBridge
    ): String {
        val model = resolveModel(config.baseUrl, config.modelId)
        require(model.supportsGeneralVision) {
            "${model.shortName} is an OCR-only model. Download LFM2.5-VL 450M for on-device visual Q&A."
        }
        require(DeepReadModelManager.isModelInstalled(context, model)) {
            "${model.title} is not downloaded."
        }
        if (model.isOnnxFlorence2) {
            val bitmap = decodeFastVisionBitmap(context, Uri.parse(mediaUri), QA_IMAGE_MAX_DIM)
                ?: error("Could not decode image for Florence-2 visual Q&A.")
            return try {
                Florence2OnnxEngine.askAboutImage(context, bitmap, question, model)
            } finally {
                bitmap.recycle()
            }
        }
        require(backend.isAvailable()) {
            "On-device llama.cpp runtime is not bundled in this APK."
        }

        val modelPath = DeepReadModelManager.ggufFile(context, model).absolutePath
        val mmprojPath = DeepReadModelManager.mmprojFile(context, model).absolutePath
        val prompt = buildString {
            append("Answer the user's question about this image accurately and concisely.\n")
            if (config.customPromptInstructions.isNotBlank()) {
                append("User preferences: ").append(config.customPromptInstructions).append('\n')
            }
            append("Question: ").append(question.trim())
        }
        return runVisionPrompt(
            context = context,
            mediaUri = mediaUri,
            modelPath = modelPath,
            mmprojPath = mmprojPath,
            prompt = prompt,
            maxDimension = QA_IMAGE_MAX_DIM,
            maxTokens = config.analysisMaxTokens.coerceAtLeast(128),
            backend = backend
        ).trim()
    }

    fun extractMultimodalKnowledge(
        context: Context,
        mediaUri: String,
        prompt: String,
        config: AiConfig,
        backend: DeepReadBackend = LlamaCppBridge
    ): String {
        val model = resolveModel(config.baseUrl, config.modelId)
        require(model.supportsGeneralVision) {
            "${model.shortName} is an OCR-only model. Download a general-vision model (e.g. LFM2.5-VL 450M) for on-device multimodal knowledge extraction."
        }
        require(DeepReadModelManager.isModelInstalled(context, model)) {
            "${model.title} is not downloaded. Install it in AI & API Key Settings → Models."
        }
        if (model.isOnnxFlorence2) {
            val bitmap = decodeFastVisionBitmap(context, Uri.parse(mediaUri), QA_IMAGE_MAX_DIM)
                ?: error("Could not decode image for Florence-2 multimodal extraction.")
            return try {
                Florence2OnnxEngine.describeForKnowledge(context, bitmap, model)
            } finally {
                bitmap.recycle()
            }
        }
        require(backend.isAvailable()) {
            "On-device llama.cpp runtime is not bundled in this APK."
        }
        val modelPath = DeepReadModelManager.ggufFile(context, model).absolutePath
        val mmprojPath = DeepReadModelManager.mmprojFile(context, model).absolutePath
        return runVisionPrompt(
            context = context,
            mediaUri = mediaUri,
            modelPath = modelPath,
            mmprojPath = mmprojPath,
            prompt = prompt,
            maxDimension = QA_IMAGE_MAX_DIM,
            maxTokens = 640,
            backend = backend
        ).trim()
    }

    internal fun buildFocusedVisionPrompt(customInstructions: String = ""): String = buildString {
        append(
            """
            Describe this photo for a gallery organizer. Do NOT transcribe long text; focus on visual content, subject, setting, and category.
            Return ONLY valid JSON with this exact schema:
            {"title":"Short 3-6 word title","description":"1-2 clear sentences describing the scene or subject.","tags":["Tag 1","Tag 2","Tag 3","Tag 4","Tag 5"],"collections":["Album 1","Album 2"]}
            Rules:
            - Provide 4 to 8 concise tags in Title Case.
            - Provide 1 to 3 distinct album/collection names in Title Case.
            - No markdown fences or extra commentary.
            """.trimIndent()
        )
        val extra = customInstructions.trim()
        if (extra.isNotBlank()) {
            append("\nAdditional preferences: ").append(extra)
        }
    }

    internal fun parseLocalVisionResponse(
        mediaUri: String,
        rawText: String,
        modelUsed: String
    ): AiMediaAnalysis {
        val trimmed = rawText.trim()
        // 1. Prefer structured JSON parsing via CustomAiClient when a JSON object is present.
        if (trimmed.contains('{')) {
            val parsed = runCatching {
                CustomAiClient.parseAnalysisJson(
                    mediaUri = mediaUri,
                    rawText = trimmed,
                    modelUsed = modelUsed
                )
            }.getOrNull()
            if (parsed != null && (parsed.description.isNotBlank() || parsed.tags.isNotEmpty() || parsed.suggestedCollections.isNotEmpty())) {
                return parsed
            }
        }

        // 2. Resilient fallback for small VLMs that emit `Title:` / `Description:` / `Tags:` / `Albums:`
        // lines or malformed fenced JSON. Strip markdown code fences and structural JSON-only lines so
        // markers like ```json are never captured as the description.
        val stripped = trimmed
            .replace(Regex("(?s)<think>.*?</think>"), "")
            .lines()
            .filterNot { rawLine ->
                val t = rawLine.trim()
                t.startsWith("```") || t == "{" || t == "}" || t == "}," || t == "[" || t == "]" || t == "]," || t == ","
            }
            .joinToString("\n")
            .trim()

        var title = ""
        var description = ""
        val rawTags = mutableListOf<String>()
        val rawCollections = mutableListOf<String>()

        for (rawLine in stripped.lines()) {
            val line = rawLine.trim().removePrefix("-").removePrefix("*").trim()
            if (line.isBlank()) continue
            val colonIdx = line.indexOf(':')
            if (colonIdx > 0) {
                val key = line.substring(0, colonIdx).trim().trim('"', '\'').lowercase()
                val value = line.substring(colonIdx + 1)
                    .trim()
                    .trimEnd(',')
                    .trim()
                    .trim('[', ']')
                    .trim()
                    .trim('"', '\'')
                when {
                    key == "title" -> if (title.isBlank()) title = value
                    key == "description" || key == "summary" || key == "caption" -> {
                        if (value.isNotBlank()) {
                            description = if (description.isBlank()) value else "$description $value"
                        }
                    }
                    key == "tags" || key == "keywords" -> {
                        rawTags += value.split(',', ';', '|')
                            .map { it.trim().trim('"', '\'').removePrefix("#").trim() }
                            .filter { it.isNotBlank() }
                    }
                    key == "albums" || key == "album" || key == "collections" || key == "collection" -> {
                        rawCollections += value.split(',', ';', '|')
                            .map { it.trim().trim('"', '\'').trim() }
                            .filter { it.isNotBlank() }
                    }
                }
            } else if (description.isBlank()) {
                description = line.trimEnd(',').trim().trim('"', '\'')
            }
        }

        val cleanDescription = description.ifBlank { stripped.take(320) }.trim()
        require(cleanDescription.isNotBlank() || title.isNotBlank() || rawTags.isNotEmpty() || rawCollections.isNotEmpty()) {
            "On-device vision model returned incomplete or fence-only output."
        }
        val cleanTitle = title.ifBlank {
            cleanDescription.split('.', '\n').firstOrNull()?.trim()?.take(64).orEmpty().ifBlank { "Analyzed Image" }
        }
        val cleanTags = MetadataNameNormalizer.normalizeTags(rawTags)
        val cleanCollections = MetadataNameNormalizer.normalizeCollectionNames(rawCollections)

        return AiMediaAnalysis(
            mediaUri = mediaUri,
            title = cleanTitle,
            description = cleanDescription,
            tags = cleanTags,
            suggestedCollection = cleanCollections.firstOrNull().orEmpty(),
            suggestedCollections = cleanCollections,
            modelUsed = modelUsed,
            status = AiMediaAnalysis.STATUS_COMPLETED
        )
    }

    private fun runVisionPrompt(
        context: Context,
        mediaUri: String,
        modelPath: String,
        mmprojPath: String,
        prompt: String,
        maxDimension: Int,
        maxTokens: Int,
        backend: DeepReadBackend
    ): String {
        val uri = Uri.parse(mediaUri)
        val bitmap = decodeFastVisionBitmap(context, uri, maxDimension)
            ?: error("Could not decode image for on-device vision analysis.")

        if (backend === LlamaCppBridge && LlamaCppBridge.customBackend == null) {
            val width = bitmap.width
            val height = bitmap.height
            val rgbBytes = try {
                LlamaCppBridge.bitmapToRgbBytes(bitmap)
            } finally {
                bitmap.recycle()
            }
            return backend.extractDocumentRgb(
                modelPath = modelPath,
                mmprojPath = mmprojPath,
                rgbBytes = rgbBytes,
                width = width,
                height = height,
                prompt = prompt,
                maxTokens = maxTokens,
                threads = DEFAULT_THREADS
            )
        }

        val tempJpeg = File(context.cacheDir, "local_vlm_${java.util.UUID.randomUUID()}.jpg")
        return try {
            try {
                tempJpeg.outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
            } finally {
                bitmap.recycle()
            }
            backend.extractDocument(
                modelPath = modelPath,
                mmprojPath = mmprojPath,
                imagePath = tempJpeg.absolutePath,
                prompt = prompt,
                maxTokens = maxTokens,
                threads = DEFAULT_THREADS
            )
        } finally {
            runCatching { tempJpeg.delete() }
        }
    }

    private fun decodeFastVisionBitmap(
        context: Context,
        uri: Uri,
        maxDimension: Int
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val targetUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                uri.scheme == ContentResolver.SCHEME_CONTENT
            ) {
                runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
            } else {
                uri
            }
            val decoded = runCatching {
                val source = if (uri.scheme == null || uri.scheme == ContentResolver.SCHEME_FILE || uri.scheme == "file") {
                    val file = File(uri.path ?: uri.toString())
                    if (file.exists() && file.canRead()) {
                        ImageDecoder.createSource(file)
                    } else {
                        ImageDecoder.createSource(context.contentResolver, targetUri)
                    }
                } else {
                    ImageDecoder.createSource(context.contentResolver, targetUri)
                }
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                    val w = info.size.width
                    val h = info.size.height
                    val longest = maxOf(w, h)
                    if (longest > maxDimension && longest > 0) {
                        val scale = maxDimension.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (w * scale).roundToInt().coerceAtLeast(1),
                            (h * scale).roundToInt().coerceAtLeast(1)
                        )
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }
        return FaceImageDecoder.decodeOrientedImage(context, uri, maxDimension = maxDimension)?.bitmap
    }
}
