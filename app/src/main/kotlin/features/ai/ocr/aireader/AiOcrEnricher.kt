package com.amresalehin.emre.ai.ocr.aireader

import android.content.Context
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.client.AiClient
import com.amresalehin.emre.ai.client.TruncatedJson
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import com.amresalehin.emre.ai.ocr.OcrLanguageResult
import com.amresalehin.emre.ai.ocr.OcrResultStatus
import org.json.JSONObject

/**
 * Structured output returned by the text-only AI OCR enrichment pass.
 */
data class AiOcrEnrichment(
    val hasMeaningfulText: Boolean,
    val documentType: String = "",
    val summary: String = "",
    val cleanText: String,
    val tags: List<String> = emptyList(),
    val modelId: String
)

/**
 * AI OCR text-enrichment engine.
 *
 * Runs configured cloud/local providers or on-device GGUF models over already-parsed OCR text
 * (from Tier-1 ML Kit / PP-OCRv5 / Tesseract or Tier-2 VLM OCR) to fix raw OCR text into clean
 * readable text using a minimal `{"clean_text":"..."}` JSON schema.
 *
 * Results are stored under `engine_id = "ai_ocr_enrichment"` so original raw OCR text and
 * bounding boxes remain untouched.
 */
object AiOcrEnricher {

    const val ENGINE_ID = "ai_ocr_enrichment"
    const val LANGUAGE_CODE = "enriched"
    private const val DEFAULT_THREADS = 4
    private const val PREFS_NAME = "deep_read_vlm_prefs"
    private const val KEY_CUSTOM_ENRICHMENT_PROMPT = "custom_ai_ocr_enrichment_prompt"
    private const val KEY_CUSTOM_SYSTEM_PROMPT = "custom_ai_ocr_system_prompt"
    private const val KEY_CUSTOM_FINAL_PROMPT_OVERRIDE = "custom_ai_ocr_final_prompt_override"

    val DEFAULT_ENRICHMENT_INSTRUCTIONS: String = """
        Fix the raw OCR text.

        Return ONLY valid JSON matching the required schema:
        {
        "clean_text":"fixed text"
        }

        If No meaningful text is found return -
        {
        "clean_text":""
        }
    """.trimIndent()

    fun getCustomEnrichmentPrompt(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_CUSTOM_ENRICHMENT_PROMPT, "").orEmpty()
    }

    fun setCustomEnrichmentPrompt(context: Context, prompt: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() || trimmed == DEFAULT_ENRICHMENT_INSTRUCTIONS) {
            prefs.edit().remove(KEY_CUSTOM_ENRICHMENT_PROMPT).apply()
        } else {
            prefs.edit().putString(KEY_CUSTOM_ENRICHMENT_PROMPT, trimmed).apply()
        }
    }

    fun resolveEnrichmentInstructions(context: Context): String =
        getCustomEnrichmentPrompt(context).trim().ifBlank { DEFAULT_ENRICHMENT_INSTRUCTIONS }

    fun getCustomSystemPrompt(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_CUSTOM_SYSTEM_PROMPT, "").orEmpty()
    }

    fun setCustomSystemPrompt(context: Context, prompt: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(KEY_CUSTOM_SYSTEM_PROMPT).apply()
        } else {
            prefs.edit().putString(KEY_CUSTOM_SYSTEM_PROMPT, trimmed).apply()
        }
    }

    fun getCustomFinalPromptOverride(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_CUSTOM_FINAL_PROMPT_OVERRIDE, "").orEmpty()
    }

    fun setCustomFinalPromptOverride(context: Context, prompt: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(KEY_CUSTOM_FINAL_PROMPT_OVERRIDE).apply()
        } else {
            prefs.edit().putString(KEY_CUSTOM_FINAL_PROMPT_OVERRIDE, trimmed).apply()
        }
    }

    /**
     * GBNF grammar enforced at sampling time by llama.cpp:
     * {"clean_text":string}
     */
    internal val ENRICHMENT_GBNF_GRAMMAR: String = """
        root   ::= "{" ws "\"clean_text\":" ws string ws "}" ws
        string ::= "\"" ([^"\\\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}))* "\""
        ws     ::= [ \t\n\r]*
    """.trimIndent()

    fun installedModels(context: Context): List<VlmOcrModel> =
        VlmOcrModel.GENERAL_VISION_PRIORITY.filter { model ->
            !model.isOnnxFlorence2 &&
                VlmModelManager.isValidGgufFile(VlmModelManager.ggufFile(context, model))
        }

    suspend fun isEnrichmentReady(
        context: Context,
        backend: VlmOcrBackend = LlamaCppBridge
    ): Boolean {
        val appCtx = context.applicationContext
        val config = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.OCR_VLM)
        }.getOrNull()
        if (config != null && config.isConfigured) {
            if (LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                val resolvedModel = LocalVlmVisionAnalyzer.resolveModel(config.baseUrl, config.modelId)
                return resolvedModel.supportsGeneralVision &&
                    !resolvedModel.isOnnxFlorence2 &&
                    VlmModelManager.isValidGgufFile(VlmModelManager.ggufFile(appCtx, resolvedModel)) &&
                    backend.isAvailable()
            }
            if (!config.strictLocalOnly || config.isLocalEndpoint) {
                return true
            }
        }
        return installedModels(appCtx).isNotEmpty() && backend.isAvailable()
    }

    fun previewEnrichmentPrompt(
        instructions: String,
        finalPromptOverride: String = ""
    ): String {
        val customFinal = finalPromptOverride.trim()
        if (customFinal.isNotEmpty()) return customFinal
        return buildEnrichmentPrompt(
            rawOcrText = "<Raw OCR text extracted from the image>",
            instructions = instructions
        )
    }

    suspend fun enrichTextWithConfiguredProvider(
        context: Context,
        rawOcrText: String,
        backend: VlmOcrBackend = LlamaCppBridge
    ): AiOcrEnrichment {
        val trimmedInput = rawOcrText.trim()
        if (trimmedInput.isEmpty()) {
            return AiOcrEnrichment(
                hasMeaningfulText = false,
                cleanText = "",
                modelId = ""
            )
        }
        val config = runCatching {
            AiPreferencesManager(context.applicationContext).currentConfigFor(AiFeatureSlot.OCR_VLM)
        }.getOrNull()

        if (config != null && config.isConfigured) {
            if (LocalVlmVisionAnalyzer.isOnDeviceEndpoint(config.baseUrl)) {
                val resolvedModel = LocalVlmVisionAnalyzer.resolveModel(config.baseUrl, config.modelId)
                return enrichText(
                    context = context,
                    rawOcrText = trimmedInput,
                    model = resolvedModel,
                    backend = backend
                )
            }
            if (!config.strictLocalOnly || config.isLocalEndpoint) {
                val prompt = buildEnrichmentPrompt(
                    rawOcrText = trimmedInput,
                    instructions = resolveEnrichmentInstructions(context),
                    finalPromptOverride = getCustomFinalPromptOverride(context)
                )
                val customSystemPrompt = getCustomSystemPrompt(context).trim().ifBlank { null }
                val rawJson = AiClient.shared.streamChat(
                    config = config,
                    messages = listOf(AiChatMessage("user", prompt)),
                    systemPrompt = customSystemPrompt,
                    temperature = config.analysisTemperature.toDouble(),
                    maxTokens = config.analysisMaxTokens,
                    onDelta = {}
                ).getOrThrow()
                return parseEnrichmentJson(
                    rawOutput = rawJson,
                    fallbackText = trimmedInput,
                    modelId = config.modelId
                )
            }
        }
        return enrichText(
            context = context,
            rawOcrText = trimmedInput,
            backend = backend
        )
    }

    fun enrichText(
        context: Context,
        rawOcrText: String,
        model: VlmOcrModel = installedModels(context).firstOrNull() ?: VlmOcrModel.LFM2_5_VL_450M,
        backend: VlmOcrBackend = LlamaCppBridge
    ): AiOcrEnrichment {
        require(model.supportsGeneralVision && !model.isOnnxFlorence2) {
            "${model.shortName} cannot run text-only AI OCR enrichment. Download a GGUF local VLM (e.g. LFM2.5-VL 450M, SmolVLM2 500M, Qwen3.5 0.8B, or Phi-4 Multimodal)."
        }
        val gguf = VlmModelManager.ggufFile(context, model)
        require(VlmModelManager.isValidGgufFile(gguf)) {
            "${model.title} is not downloaded. Install it in AI & API Key Settings → Models."
        }
        require(backend.isAvailable()) {
            "On-device llama.cpp runtime is not bundled in this APK."
        }

        val trimmedInput = rawOcrText.trim()
        if (trimmedInput.isEmpty()) {
            return AiOcrEnrichment(
                hasMeaningfulText = false,
                cleanText = "",
                modelId = model.id
            )
        }

        val basePrompt = buildEnrichmentPrompt(
            rawOcrText = trimmedInput,
            instructions = resolveEnrichmentInstructions(context),
            finalPromptOverride = getCustomFinalPromptOverride(context)
        )
        val customSystemPrompt = getCustomSystemPrompt(context).trim()
        val prompt = if (customSystemPrompt.isNotEmpty()) {
            "$customSystemPrompt\n\n$basePrompt"
        } else {
            basePrompt
        }
        val rawJson = backend.generateText(
            modelPath = gguf.absolutePath,
            prompt = prompt,
            grammar = ENRICHMENT_GBNF_GRAMMAR,
            maxTokens = 0,
            threads = DEFAULT_THREADS
        )
        return parseEnrichmentJson(
            rawOutput = rawJson,
            fallbackText = trimmedInput,
            modelId = model.id
        )
    }

    fun toOcrLanguageResult(enrichment: AiOcrEnrichment): OcrLanguageResult {
        val modelName = VlmOcrModel.entries.firstOrNull {
            it.id.equals(enrichment.modelId, ignoreCase = true)
        }?.shortName ?: enrichment.modelId.ifBlank { "AI" }
        val formattedText = buildFormattedDisplayText(enrichment)
        return OcrLanguageResult(
            languageCode = LANGUAGE_CODE,
            languageName = "AI OCR ($modelName)",
            engine = ENGINE_ID,
            status = if (enrichment.hasMeaningfulText && enrichment.cleanText.isNotBlank()) {
                OcrResultStatus.SUCCESS
            } else {
                OcrResultStatus.EMPTY
            },
            text = formattedText,
            modelId = enrichment.modelId
        )
    }

    internal fun buildFormattedDisplayText(enrichment: AiOcrEnrichment): String {
        if (!enrichment.hasMeaningfulText || enrichment.cleanText.isBlank()) return ""
        return enrichment.cleanText.trim()
    }

    internal fun buildEnrichmentPrompt(
        rawOcrText: String,
        instructions: String = DEFAULT_ENRICHMENT_INSTRUCTIONS,
        finalPromptOverride: String = ""
    ): String {
        val previewPlaceholderRegex = Regex("<Raw OCR text[^>]*>")
        val customFinal = finalPromptOverride.trim()
        if (customFinal.isNotEmpty()) {
            val hasPreviewPlaceholder = previewPlaceholderRegex.containsMatchIn(customFinal)
            val hasTokenPlaceholder = customFinal.contains("{{raw_ocr_text}}")
            val resolved = customFinal
                .replace(previewPlaceholderRegex, Regex.escapeReplacement(rawOcrText))
                .replace("{{raw_ocr_text}}", rawOcrText)
            return if (hasPreviewPlaceholder || hasTokenPlaceholder) {
                resolved
            } else {
                "$resolved\n\nRAW OCR TEXT:\n$rawOcrText"
            }
        }
        val effectiveInstructions = instructions.trim().ifBlank { DEFAULT_ENRICHMENT_INSTRUCTIONS }
        if (previewPlaceholderRegex.containsMatchIn(effectiveInstructions) ||
            effectiveInstructions.contains("{{raw_ocr_text}}")
        ) {
            return effectiveInstructions
                .replace(previewPlaceholderRegex, Regex.escapeReplacement(rawOcrText))
                .replace("{{raw_ocr_text}}", rawOcrText)
        }
        return buildString {
            append(effectiveInstructions)
            append("\n\nRAW OCR TEXT:\n")
            append(rawOcrText)
        }
    }

    internal fun parseEnrichmentJson(
        rawOutput: String,
        fallbackText: String,
        modelId: String
    ): AiOcrEnrichment {
        val cleanedOutput = stripThinkingAndFences(rawOutput)
        val start = cleanedOutput.indexOf('{')
        val end = cleanedOutput.lastIndexOf('}')
        val slice = if (start >= 0 && end > start) cleanedOutput.substring(start, end + 1) else cleanedOutput
        val escapedSlice = escapeRawControlCharsInJsonStrings(slice)
        val escapedAll = escapeRawControlCharsInJsonStrings(cleanedOutput)

        val candidates = buildList {
            if (slice.isNotBlank()) add(slice)
            if (escapedSlice != slice && escapedSlice.isNotBlank()) add(escapedSlice)
            addAll(TruncatedJson.repairCandidates(escapedAll))
        }
        for (candidate in candidates) {
            if (candidate.isBlank()) continue
            val obj = runCatching { JSONObject(candidate) }.getOrNull() ?: continue
            val hasExplicitFlag = obj.has("has_meaningful_text")
            val flagMeaningful = obj.optBoolean("has_meaningful_text", true)
            if (hasExplicitFlag && !flagMeaningful) {
                return AiOcrEnrichment(
                    hasMeaningfulText = false,
                    cleanText = "",
                    modelId = modelId
                )
            }
            if (obj.has("clean_text")) {
                val cleanText = obj.optString("clean_text", "")
                    .replace("\r\n", "\n")
                    .replace("\r", "\n")
                    .trim()
                val meaningful = cleanText.isNotEmpty()
                return AiOcrEnrichment(
                    hasMeaningfulText = meaningful,
                    cleanText = cleanText,
                    modelId = modelId
                )
            }
        }
        return AiOcrEnrichment(
            hasMeaningfulText = fallbackText.isNotBlank(),
            cleanText = fallbackText,
            modelId = modelId
        )
    }

    private fun stripThinkingAndFences(raw: String): String {
        val withoutClosedThink = raw.replace(
            Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE),
            ""
        )
        val closingTag = "</think>"
        val lastCloseIdx = withoutClosedThink.lastIndexOf(closingTag, ignoreCase = true)
        val withoutStrayClose = if (lastCloseIdx >= 0) {
            withoutClosedThink.substring(lastCloseIdx + closingTag.length)
        } else {
            withoutClosedThink
        }
        val withoutThink = withoutStrayClose.replace(
            Regex("""<think>[\s\S]*$""", RegexOption.IGNORE_CASE),
            ""
        )
        return withoutThink
            .replace(Regex("""```(?:json)?""", RegexOption.IGNORE_CASE), "")
            .replace("```", "")
            .trim()
    }

    private fun escapeRawControlCharsInJsonStrings(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        var inStr = false
        var escaped = false
        for (c in raw) {
            if (inStr) {
                if (escaped) {
                    sb.append(c)
                    escaped = false
                } else when (c) {
                    '\\' -> {
                        sb.append(c)
                        escaped = true
                    }
                    '"' -> {
                        sb.append(c)
                        inStr = false
                    }
                    '\n' -> sb.append("\\n")
                    '\r' -> {}
                    '\t' -> sb.append("\\t")
                    else -> sb.append(c)
                }
            } else {
                if (c == '"') inStr = true
                sb.append(c)
            }
        }
        return sb.toString()
    }
}
