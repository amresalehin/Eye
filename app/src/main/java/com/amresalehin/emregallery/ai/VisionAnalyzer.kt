package com.amresalehin.emregallery.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.face.FaceImageDecoder
import com.amresalehin.emregallery.ocr.vlm.DeepReadBackend
import com.amresalehin.emregallery.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ocr.vlm.LlamaCppBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class VisionExecutionSource(val label: String) {
    CLOUD("Cloud VLM"),
    LOCAL_GGUF("On-device VLM")
}

data class VisionAnalysisOutcome(
    val analysis: AiMediaAnalysis,
    val source: VisionExecutionSource
)

data class VisionRoutePreview(
    val preferredSource: VisionExecutionSource?,
    val localModelName: String? = null,
    val cloudBlockedReason: String? = null,
    val isOffline: Boolean = false
) {
    val canAnalyze: Boolean get() = preferredSource != null
}

/**
 * Provider-agnostic vision analysis contract shared by cloud BYOK APIs and
 * on-device GGUF Vision-Language Models (`llama.cpp` / `libmtmd`).
 */
interface VisionAnalyzer {
    val source: VisionExecutionSource

    suspend fun isAvailable(context: Context, config: AiConfig): Boolean

    suspend fun analyze(
        context: Context,
        mediaUri: String,
        config: AiConfig,
        relativePathHint: String? = null
    ): Result<VisionAnalysisOutcome>
}

object UnifiedVisionPrompt {
    val VALID_CATEGORIES: Set<String> = setOf(
        "document",
        "receipt",
        "screenshot",
        "photo",
        "artwork",
        "note"
    )

    const val UNIFIED_JSON_SCHEMA_PROMPT: String = """Analyze this image and return ONLY a valid JSON object with this exact schema:
{
  "description": "Concise 1-2 sentence natural description of the scene or document.",
  "tags": ["tag1", "tag2", "tag3", "tag4", "tag5"],
  "category": "document | receipt | screenshot | photo | artwork | note",
  "detected_languages": ["en"],
  "extracted_text_markdown": "Clean formatted text or table if text is present, else null"
}
Rules:
- Return ONLY raw JSON with no markdown code fences or extra commentary.
- Choose exactly one lowercase category from: document, receipt, screenshot, photo, artwork, note.
- Provide 3 to 7 concise, searchable tags in Title Case.
- Set extracted_text_markdown to null if there is no meaningful legible text in the image."""
}

class CloudVisionAnalyzer(
    private val client: CustomAiClient = CustomAiClient()
) : VisionAnalyzer {

    override val source: VisionExecutionSource = VisionExecutionSource.CLOUD

    override suspend fun isAvailable(context: Context, config: AiConfig): Boolean =
        config.isConfigured

    override suspend fun analyze(
        context: Context,
        mediaUri: String,
        config: AiConfig,
        relativePathHint: String?
    ): Result<VisionAnalysisOutcome> {
        return client.analyzeImage(
            context = context,
            mediaUri = mediaUri,
            config = config,
            relativePathHint = relativePathHint
        ).map { analysis ->
            VisionAnalysisOutcome(
                analysis = analysis,
                source = VisionExecutionSource.CLOUD
            )
        }
    }
}

class LocalGgufVisionAnalyzer(
    private val backend: DeepReadBackend = LlamaCppBridge,
    private val parserClient: CustomAiClient = CustomAiClient(),
    private val releaseAfterInference: Boolean = true
) : VisionAnalyzer {

    override val source: VisionExecutionSource = VisionExecutionSource.LOCAL_GGUF

    fun resolveInstalledModel(context: Context): DeepReadModel? {
        val selected = DeepReadModelManager.getSelectedModel(context)
        if (selected.supportsGeneralVision && DeepReadModelManager.isModelInstalled(context, selected)) {
            return selected
        }
        return DeepReadModel.GENERAL_VISION_PRIORITY.firstOrNull { model ->
            DeepReadModelManager.isModelInstalled(context, model)
        }
    }

    override suspend fun isAvailable(context: Context, config: AiConfig): Boolean =
        backend.isAvailable() && resolveInstalledModel(context) != null

    override suspend fun analyze(
        context: Context,
        mediaUri: String,
        config: AiConfig,
        relativePathHint: String?
    ): Result<VisionAnalysisOutcome> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val model = resolveInstalledModel(context)
                ?: throw IllegalStateException(
                    "No offline general-vision model installed. Download Qwen3-VL 2B or SmolVLM2 500M in OCR Settings."
                )
            if (!backend.isAvailable()) {
                throw IllegalStateException("On-device llama.cpp runtime is not bundled in this APK yet.")
            }

            val modelPath = DeepReadModelManager.ggufFile(context, model).absolutePath
            val mmprojPath = DeepReadModelManager.mmprojFile(context, model).absolutePath
            val prompt = UnifiedVisionPrompt.UNIFIED_JSON_SCHEMA_PROMPT
            var tempImage: File? = null

            try {
                val decoded = FaceImageDecoder.decodeOrientedImage(
                    context = context,
                    uri = Uri.parse(mediaUri),
                    maxDimension = MAX_LOCAL_VLM_DIMENSION
                ) ?: error("Could not decode image for local VLM analysis.")

                val rawOutput = if (backend === LlamaCppBridge && LlamaCppBridge.customBackend == null) {
                    val width = decoded.bitmap.width
                    val height = decoded.bitmap.height
                    val rgbBytes = try {
                        LlamaCppBridge.bitmapToRgbBytes(decoded.bitmap)
                    } finally {
                        decoded.bitmap.recycle()
                    }
                    backend.extractDocumentRgb(
                        modelPath = modelPath,
                        mmprojPath = mmprojPath,
                        rgbBytes = rgbBytes,
                        width = width,
                        height = height,
                        prompt = prompt,
                        maxTokens = DEFAULT_MAX_TOKENS,
                        threads = DEFAULT_THREADS
                    ).trim()
                } else {
                    val jpegFile = File(context.cacheDir, "local_vlm_${System.currentTimeMillis()}.jpg")
                    tempImage = jpegFile
                    try {
                        jpegFile.outputStream().use { out ->
                            decoded.bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                        }
                    } finally {
                        decoded.bitmap.recycle()
                    }
                    backend.extractDocument(
                        modelPath = modelPath,
                        mmprojPath = mmprojPath,
                        imagePath = jpegFile.absolutePath,
                        prompt = prompt,
                        maxTokens = DEFAULT_MAX_TOKENS,
                        threads = DEFAULT_THREADS
                    ).trim()
                }

                val parsed = parserClient.parseAnalysisJson(
                    mediaUri = mediaUri,
                    rawText = rawOutput,
                    modelUsed = "local:${model.id}"
                )
                VisionAnalysisOutcome(
                    analysis = parsed,
                    source = VisionExecutionSource.LOCAL_GGUF
                )
            } finally {
                tempImage?.let { file -> runCatching { file.delete() } }
                if (releaseAfterInference) {
                    runCatching { backend.release() }
                }
            }
        }
    }

    companion object {
        private const val MAX_LOCAL_VLM_DIMENSION = 1024
        private const val DEFAULT_MAX_TOKENS = 768
        private const val DEFAULT_THREADS = 4
    }
}

/**
 * Smart hybrid router:
 * - Uses Cloud VLM when online, configured, and permitted by [AiPrivacyGuard].
 * - Automatically routes to [LocalGgufVisionAnalyzer] when offline, in Strict Local-Only mode,
 *   on Locked Folder / excluded-folder items, or when cloud fails due to connectivity.
 */
class HybridVisionRouter(
    private val cloudAnalyzer: VisionAnalyzer = CloudVisionAnalyzer(),
    private val localAnalyzer: LocalGgufVisionAnalyzer = LocalGgufVisionAnalyzer(),
    private val isOnlineProvider: (Context) -> Boolean = ::isDeviceOnline
) {

    suspend fun describeRoute(
        context: Context,
        mediaUri: String,
        config: AiConfig,
        relativePathHint: String? = null
    ): VisionRoutePreview {
        val localModel = localAnalyzer.resolveInstalledModel(context)
        val localReady = localAnalyzer.isAvailable(context, config)
        val privacyDecision = AiPrivacyGuard.checkCloudUploadAllowed(
            context = context,
            mediaUri = mediaUri,
            config = config,
            relativePathHint = relativePathHint
        )
        val online = isOnlineProvider(context)
        val cloudReady = cloudAnalyzer.isAvailable(context, config) && privacyDecision.isAllowed && online

        return when {
            cloudReady -> VisionRoutePreview(
                preferredSource = VisionExecutionSource.CLOUD,
                localModelName = localModel?.shortName,
                cloudBlockedReason = null,
                isOffline = false
            )
            localReady -> VisionRoutePreview(
                preferredSource = VisionExecutionSource.LOCAL_GGUF,
                localModelName = localModel?.shortName,
                cloudBlockedReason = privacyDecision.blockedReason,
                isOffline = !online
            )
            else -> VisionRoutePreview(
                preferredSource = null,
                localModelName = null,
                cloudBlockedReason = privacyDecision.blockedReason
                    ?: if (!online && config.isConfigured) {
                        "Device is offline and no local VLM (Qwen3-VL 2B or SmolVLM2 500M) is installed."
                    } else {
                        null
                    },
                isOffline = !online
            )
        }
    }

    suspend fun analyze(
        context: Context,
        mediaUri: String,
        config: AiConfig,
        relativePathHint: String? = null
    ): Result<VisionAnalysisOutcome> {
        val privacyDecision = AiPrivacyGuard.checkCloudUploadAllowed(
            context = context,
            mediaUri = mediaUri,
            config = config,
            relativePathHint = relativePathHint
        )
        val online = isOnlineProvider(context)
        val localReady = localAnalyzer.isAvailable(context, config)

        if (!privacyDecision.isAllowed) {
            if (localReady) {
                return localAnalyzer.analyze(context, mediaUri, config, relativePathHint)
            }
            return Result.failure(IllegalStateException(privacyDecision.blockedReason ?: "Cloud AI upload blocked by privacy policy."))
        }

        if (!online || !cloudAnalyzer.isAvailable(context, config)) {
            if (localReady) {
                return localAnalyzer.analyze(context, mediaUri, config, relativePathHint)
            }
            val reason = if (!online) {
                "Device is offline and no local VLM is installed."
            } else {
                "No AI provider configured and no local VLM is installed."
            }
            return Result.failure(IllegalStateException(reason))
        }

        val cloudResult = cloudAnalyzer.analyze(context, mediaUri, config, relativePathHint)
        if (cloudResult.isSuccess) return cloudResult

        val cloudErr = cloudResult.exceptionOrNull()
        if (localReady && isNetworkFailure(cloudErr)) {
            return localAnalyzer.analyze(context, mediaUri, config, relativePathHint)
        }
        return cloudResult
    }

    private fun isNetworkFailure(error: Throwable?): Boolean {
        var current = error
        while (current != null) {
            if (current is IOException) return true
            current = current.cause
        }
        return false
    }

    companion object {
        fun isDeviceOnline(context: Context): Boolean {
            return runCatching {
                val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return@runCatching true
                val activeNetwork = cm.activeNetwork ?: return@runCatching false
                val caps = cm.getNetworkCapabilities(activeNetwork) ?: return@runCatching false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }.getOrDefault(true)
        }
    }
}
