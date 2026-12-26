package com.amresalehin.emregallery.intelligence.research

import android.content.Context
import android.util.Base64
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.intelligence.ask.AiChatMessage
import com.amresalehin.emregallery.intelligence.ask.CustomAiClient
import com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.VaultToolRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class EmreImageGenProvider(val key: String, val label: String, val defaultBaseUrl: String, val defaultModel: String) {
    OPENAI_COMPAT("openai", "OpenAI-Compatible", "https://api.openai.com/v1", "gpt-image-1"),
    REPLICATE("replicate", "Replicate", "https://api.replicate.com/v1", "black-forest-labs/flux-schnell");

    companion object {
        fun fromKey(raw: String?): EmreImageGenProvider =
            entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: OPENAI_COMPAT
    }
}

data class EmreImageGenConfig(
    val provider: EmreImageGenProvider = EmreImageGenProvider.OPENAI_COMPAT,
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val size: String = "1024x1024"
) {
    val effectiveBaseUrl: String
        get() = baseUrl.trim().trimEnd('/').ifBlank { provider.defaultBaseUrl }
    val effectiveModel: String
        get() = model.trim().ifBlank { provider.defaultModel }
}

object EmreImageGenSettings {
    private const val PREFS_NAME = "emre_khoj_image_gen_prefs"
    private const val KEY_PROVIDER = "provider"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_MODEL = "model"
    private const val KEY_SIZE = "size"

    fun load(context: Context): EmreImageGenConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return EmreImageGenConfig(
            provider = EmreImageGenProvider.fromKey(prefs.getString(KEY_PROVIDER, null)),
            baseUrl = prefs.getString(KEY_BASE_URL, "").orEmpty(),
            apiKey = prefs.getString(KEY_API_KEY, "").orEmpty(),
            model = prefs.getString(KEY_MODEL, "").orEmpty(),
            size = prefs.getString(KEY_SIZE, "1024x1024").orEmpty().ifBlank { "1024x1024" }
        )
    }

    fun save(context: Context, config: EmreImageGenConfig) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROVIDER, config.provider.key)
            .putString(KEY_BASE_URL, config.baseUrl.trim())
            .putString(KEY_API_KEY, config.apiKey.trim())
            .putString(KEY_MODEL, config.model.trim())
            .putString(KEY_SIZE, config.size.trim().ifBlank { "1024x1024" })
            .apply()
    }
}

data class DiagramGenerationResult(
    val format: String, // "mermaid" | "excalidraw"
    val code: String,
    val savedFile: File?
)

data class ImageGenerationResult(
    val prompt: String,
    val provider: String,
    val savedFile: File?,
    val remoteUrl: String? = null,
    val errorMessage: String? = null
)

/**
 * Native Kotlin port of Khoj's Mermaid.js diagram, Excalidraw scene, and Text-to-Image pipelines.
 */
object EmreKhojDiagramAndImageEngine {

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val VALID_MERMAID_HEADERS = listOf(
        "flowchart", "graph", "sequenceDiagram", "classDiagram",
        "stateDiagram", "erDiagram", "gantt", "pie", "mindmap", "timeline"
    )
    private val MERMAID_FENCE_REGEX = Regex("""```(?:mermaid)?\s*([\s\S]*?)\s*```""", RegexOption.IGNORE_CASE)
    private val SLUG_REGEX = Regex("""[^a-zA-Z0-9]+""")

    // -------------------------------------------------------------------------
    // Mermaid.js Diagram Generation
    // -------------------------------------------------------------------------

    suspend fun generateMermaidDiagram(
        context: Context,
        description: String,
        diagramType: String = "flowchart",
        saveToVault: Boolean = true
    ): DiagramGenerationResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cleanDesc = description.trim()
        val aiConfig = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.RESEARCH)
        }.getOrNull()
        val canUseLlm = aiConfig != null &&
            aiConfig.enabled &&
            aiConfig.baseUrl.isNotBlank() &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(aiConfig.baseUrl)

        val rawLlmOutput = if (canUseLlm) {
            val mermaidInstructions = EmreResearchPromptSettings.getUserInstructions(
                appCtx,
                EmreResearchPromptSlot.MERMAID_DIAGRAM
            )
            val mermaidSystem = EmreResearchPromptSettings.getSystemPrompt(
                appCtx,
                EmreResearchPromptSlot.MERMAID_DIAGRAM
            )
            val prompt = buildString {
                appendLine(mermaidInstructions)
                appendLine("Diagram type: $diagramType")
                appendLine("Description: $cleanDesc")
            }
            runCatching {
                val sb = StringBuilder()
                CustomAiClient().streamChat(
                    config = aiConfig,
                    messages = listOf(AiChatMessage(role = "user", content = prompt)),
                    systemPrompt = mermaidSystem,
                    temperature = 0.2,
                    maxTokens = 1024,
                    onDelta = { sb.append(it) }
                ).getOrNull() ?: sb.toString()
            }.getOrNull()
        } else null

        val mermaidCode = extractAndValidateMermaid(rawLlmOutput)
            ?: buildFallbackMermaid(cleanDesc, diagramType)

        val saved = if (saveToVault) {
            saveDiagramMarkdown(appCtx, cleanDesc, "mermaid", mermaidCode)
        } else null

        DiagramGenerationResult(format = "mermaid", code = mermaidCode, savedFile = saved)
    }

    internal fun extractAndValidateMermaid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val extracted = MERMAID_FENCE_REGEX.find(raw)?.groupValues?.getOrNull(1)?.trim()
            ?: raw.trim()
        val firstLine = extracted.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return null
        val hasValidHeader = VALID_MERMAID_HEADERS.any { header ->
            firstLine.startsWith(header, ignoreCase = true)
        }
        return if (hasValidHeader) extracted else null
    }

    internal fun buildFallbackMermaid(description: String, diagramType: String = "flowchart"): String {
        val clauses = description
            .split(Regex("""[,;.\n]|->|→|\bthen\b""", RegexOption.IGNORE_CASE))
            .map { it.trim().replace("\"", "'").take(48) }
            .filter { it.isNotEmpty() }
            .take(8)
        if (clauses.isEmpty()) {
            return "flowchart TD\n    A[\"Start\"] --> B[\"End\"]"
        }
        return when {
            diagramType.equals("mindmap", ignoreCase = true) -> buildString {
                appendLine("mindmap")
                appendLine("  root((${clauses.first()}))")
                clauses.drop(1).forEach { appendLine("    $it") }
            }.trim()
            else -> buildString {
                appendLine("flowchart TD")
                clauses.forEachIndexed { idx, label ->
                    appendLine("    N$idx[\"$label\"]")
                    if (idx > 0) appendLine("    N${idx - 1} --> N$idx")
                }
            }.trim()
        }
    }

    // -------------------------------------------------------------------------
    // Excalidraw Scene Generation
    // -------------------------------------------------------------------------

    suspend fun generateExcalidrawDiagram(
        context: Context,
        description: String,
        saveToVault: Boolean = true
    ): DiagramGenerationResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cleanDesc = description.trim()

        val aiConfig = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.RESEARCH)
        }.getOrNull()
        val canUseLlm = aiConfig != null &&
            aiConfig.enabled &&
            aiConfig.baseUrl.isNotBlank() &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(aiConfig.baseUrl)

        val nodesAndEdges = if (canUseLlm) {
            val excalidrawInstructions = EmreResearchPromptSettings.getUserInstructions(
                appCtx,
                EmreResearchPromptSlot.EXCALIDRAW_DIAGRAM
            )
            val excalidrawSystem = EmreResearchPromptSettings.getSystemPrompt(
                appCtx,
                EmreResearchPromptSlot.EXCALIDRAW_DIAGRAM
            )
            val prompt = buildString {
                appendLine(excalidrawInstructions)
                appendLine("Description: $cleanDesc")
            }
            val raw = runCatching {
                val sb = StringBuilder()
                CustomAiClient().streamChat(
                    config = aiConfig,
                    messages = listOf(AiChatMessage(role = "user", content = prompt)),
                    systemPrompt = excalidrawSystem,
                    temperature = 0.2,
                    maxTokens = 900,
                    onDelta = { sb.append(it) }
                ).getOrNull() ?: sb.toString()
            }.getOrNull()
            parseGraphSpecJson(raw)
        } else null

        val sceneJson = buildExcalidrawSceneJson(
            nodes = nodesAndEdges?.first ?: extractFallbackNodes(cleanDesc),
            edges = nodesAndEdges?.second ?: emptyList()
        )

        val saved = if (saveToVault) {
            saveRawDiagramFile(appCtx, cleanDesc, "excalidraw", sceneJson)
        } else null

        DiagramGenerationResult(format = "excalidraw", code = sceneJson, savedFile = saved)
    }

    internal fun buildExcalidrawSceneJson(
        nodes: List<Pair<String, String>>,
        edges: List<Pair<String, String>>
    ): String {
        val safeNodes = if (nodes.isEmpty()) listOf("n1" to "Concept") else nodes.take(12)
        val effectiveEdges = if (edges.isNotEmpty()) edges else {
            safeNodes.zipWithNext { a, b -> a.first to b.first }
        }

        val elements = JSONArray()
        val positions = LinkedHashMap<String, Pair<Int, Int>>()
        val boxW = 220
        val boxH = 76
        val colGap = 280
        val rowGap = 130

        safeNodes.forEachIndexed { idx, (id, label) ->
            val col = idx % 3
            val row = idx / 3
            val x = 60 + col * colGap
            val y = 60 + row * rowGap
            positions[id] = x to y

            val rectId = "rect_$id"
            val textId = "text_$id"
            elements.put(
                JSONObject()
                    .put("id", rectId)
                    .put("type", "rectangle")
                    .put("x", x)
                    .put("y", y)
                    .put("width", boxW)
                    .put("height", boxH)
                    .put("strokeColor", "#18181b")
                    .put("backgroundColor", "#f4f4f5")
                    .put("fillStyle", "solid")
                    .put("strokeWidth", 2)
                    .put("roughness", 1)
                    .put("roundness", JSONObject().put("type", 3))
                    .put("boundElements", JSONArray().put(JSONObject().put("id", textId).put("type", "text")))
            )
            elements.put(
                JSONObject()
                    .put("id", textId)
                    .put("type", "text")
                    .put("x", x + 16)
                    .put("y", y + 26)
                    .put("width", boxW - 32)
                    .put("height", 24)
                    .put("text", label.take(44))
                    .put("fontSize", 16)
                    .put("fontFamily", 1)
                    .put("textAlign", "center")
                    .put("verticalAlign", "middle")
                    .put("containerId", rectId)
                    .put("strokeColor", "#18181b")
            )
        }

        effectiveEdges.forEachIndexed { idx, (fromId, toId) ->
            val fromPos = positions[fromId] ?: return@forEachIndexed
            val toPos = positions[toId] ?: return@forEachIndexed
            val startX = fromPos.first + boxW / 2
            val startY = fromPos.second + boxH
            val dx = (toPos.first + boxW / 2) - startX
            val dy = toPos.second - startY
            elements.put(
                JSONObject()
                    .put("id", "arrow_$idx")
                    .put("type", "arrow")
                    .put("x", startX)
                    .put("y", startY)
                    .put("width", kotlin.math.abs(dx).coerceAtLeast(10))
                    .put("height", kotlin.math.abs(dy).coerceAtLeast(10))
                    .put("strokeColor", "#3f3f46")
                    .put("strokeWidth", 2)
                    .put("points", JSONArray().put(JSONArray().put(0).put(0)).put(JSONArray().put(dx).put(dy)))
                    .put("endArrowhead", "arrow")
            )
        }

        return JSONObject()
            .put("type", "excalidraw")
            .put("version", 2)
            .put("source", "https://emre.local")
            .put("elements", elements)
            .put("appState", JSONObject().put("viewBackgroundColor", "#ffffff"))
            .toString(2)
    }

    private fun parseGraphSpecJson(raw: String?): Pair<List<Pair<String, String>>, List<Pair<String, String>>>? {
        if (raw.isNullOrBlank()) return null
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return null
        val nodesArr = obj.optJSONArray("nodes") ?: return null
        val nodes = ArrayList<Pair<String, String>>()
        for (i in 0 until nodesArr.length()) {
            val n = nodesArr.optJSONObject(i) ?: continue
            val id = n.optString("id").trim()
            val label = n.optString("label").trim()
            if (id.isNotEmpty() && label.isNotEmpty()) nodes += id to label
        }
        if (nodes.isEmpty()) return null
        val edgesArr = obj.optJSONArray("edges") ?: JSONArray()
        val edges = ArrayList<Pair<String, String>>()
        for (i in 0 until edgesArr.length()) {
            val e = edgesArr.optJSONObject(i) ?: continue
            val from = e.optString("from").trim()
            val to = e.optString("to").trim()
            if (from.isNotEmpty() && to.isNotEmpty()) edges += from to to
        }
        return nodes to edges
    }

    private fun extractFallbackNodes(description: String): List<Pair<String, String>> {
        return description
            .split(Regex("""[,;.\n]|->|→|\bthen\b""", RegexOption.IGNORE_CASE))
            .map { it.trim().take(44) }
            .filter { it.isNotEmpty() }
            .take(8)
            .mapIndexed { idx, label -> "n${idx + 1}" to label }
    }

    // -------------------------------------------------------------------------
    // Text-to-Image Generation (OpenAI-Compatible & Replicate)
    // -------------------------------------------------------------------------

    suspend fun generateImage(
        context: Context,
        prompt: String,
        client: OkHttpClient = VaultToolRegistry.defaultWebClient()
    ): ImageGenerationResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            return@withContext ImageGenerationResult(prompt, "none", null, errorMessage = "Prompt cannot be empty.")
        }

        val config = EmreImageGenSettings.load(appCtx)
        if (config.apiKey.isBlank()) {
            return@withContext ImageGenerationResult(
                prompt = cleanPrompt,
                provider = config.provider.label,
                savedFile = null,
                errorMessage = "Configure an Image Generation API key in Emre Research settings first."
            )
        }

        return@withContext runCatching {
            when (config.provider) {
                EmreImageGenProvider.OPENAI_COMPAT -> generateViaOpenAiCompat(appCtx, cleanPrompt, config, client)
                EmreImageGenProvider.REPLICATE -> generateViaReplicate(appCtx, cleanPrompt, config, client)
            }
        }.getOrElse { err ->
            ImageGenerationResult(
                prompt = cleanPrompt,
                provider = config.provider.label,
                savedFile = null,
                errorMessage = err.message ?: "Image generation failed"
            )
        }
    }

    private fun generateViaOpenAiCompat(
        context: Context,
        prompt: String,
        config: EmreImageGenConfig,
        client: OkHttpClient
    ): ImageGenerationResult {
        val payload = JSONObject()
            .put("model", config.effectiveModel)
            .put("prompt", prompt)
            .put("n", 1)
            .put("size", config.size)
            .put("response_format", "b64_json")

        val req = Request.Builder()
            .url("${config.effectiveBaseUrl}/images/generations")
            .header("Authorization", "Bearer ${config.apiKey}")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return ImageGenerationResult(prompt, config.provider.label, null, errorMessage = "HTTP ${resp.code}: ${body.take(180)}")
            }
            val parsed = parseOpenAiImageResponse(body)
            val bytes = when {
                parsed.first != null -> Base64.decode(parsed.first, Base64.DEFAULT)
                parsed.second != null -> downloadImageBytes(parsed.second!!, client)
                else -> null
            }
            val file = bytes?.let { saveGeneratedImageBytes(context, prompt, it, "png") }
            return ImageGenerationResult(
                prompt = prompt,
                provider = config.provider.label,
                savedFile = file,
                remoteUrl = parsed.second,
                errorMessage = if (file == null && parsed.second == null) "No image data returned." else null
            )
        }
    }

    private fun generateViaReplicate(
        context: Context,
        prompt: String,
        config: EmreImageGenConfig,
        client: OkHttpClient
    ): ImageGenerationResult {
        val payload = JSONObject()
            .put("input", JSONObject().put("prompt", prompt))
        val req = Request.Builder()
            .url("${config.effectiveBaseUrl}/models/${config.effectiveModel}/predictions")
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Prefer", "wait")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return ImageGenerationResult(prompt, config.provider.label, null, errorMessage = "HTTP ${resp.code}: ${body.take(180)}")
            }
            val imageUrl = parseReplicateOutputUrl(body)
            val bytes = imageUrl?.let { downloadImageBytes(it, client) }
            val file = bytes?.let { saveGeneratedImageBytes(context, prompt, it, "webp") }
            return ImageGenerationResult(
                prompt = prompt,
                provider = config.provider.label,
                savedFile = file,
                remoteUrl = imageUrl,
                errorMessage = if (file == null && imageUrl == null) "No image output URL returned." else null
            )
        }
    }

    internal fun parseOpenAiImageResponse(rawJson: String): Pair<String?, String?> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null to null
        val first = root.optJSONArray("data")?.optJSONObject(0) ?: return null to null
        val b64 = first.optString("b64_json").trim().takeIf { it.isNotEmpty() }
        val url = first.optString("url").trim().takeIf { it.isNotEmpty() }
        return b64 to url
    }

    internal fun parseReplicateOutputUrl(rawJson: String): String? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val output = root.opt("output")
        return when (output) {
            is String -> output.trim().takeIf { it.startsWith("http") }
            is JSONArray -> (0 until output.length())
                .map { output.optString(it).trim() }
                .firstOrNull { it.startsWith("http") }
            else -> null
        }
    }

    private fun downloadImageBytes(url: String, client: OkHttpClient): ByteArray? {
        val req = Request.Builder().url(url).get().build()
        return runCatching {
            client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null }
        }.getOrNull()
    }

    private fun saveDiagramMarkdown(context: Context, title: String, fenceLang: String, code: String): File? {
        return runCatching {
            KnowledgeVaultManager.saveMarkdownNote(
                context = context,
                title = title.take(64).ifBlank { "Diagram" },
                body = "```$fenceLang\n$code\n```",
                tags = listOf("diagram", fenceLang),
                subFolder = "diagrams"
            )
        }.getOrNull()
    }

    private fun saveRawDiagramFile(context: Context, title: String, extension: String, content: String): File? {
        return runCatching {
            val root = KnowledgeVaultManager.resolveVaultRoot(context)
            val dir = File(root, "diagrams").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val slug = SLUG_REGEX.replace(title.lowercase(Locale.ROOT), "-").trim('-').take(36).ifBlank { "diagram" }
            File(dir, "${stamp}_${slug}.$extension").apply { writeText(content, Charsets.UTF_8) }
        }.getOrNull()
    }

    private fun saveGeneratedImageBytes(context: Context, prompt: String, bytes: ByteArray, extension: String): File? {
        return runCatching {
            val root = KnowledgeVaultManager.resolveVaultRoot(context)
            val dir = File(root, "generated").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val slug = SLUG_REGEX.replace(prompt.lowercase(Locale.ROOT), "-").trim('-').take(32).ifBlank { UUID.randomUUID().toString().take(8) }
            File(dir, "${stamp}_${slug}.$extension").apply { writeBytes(bytes) }
        }.getOrNull()
    }
}
