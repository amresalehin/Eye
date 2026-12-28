package com.amresalehin.emregallery.ai.client

import android.content.Context
import com.amresalehin.emregallery.core.preferences.AiConfig
import okhttp3.OkHttpClient
import org.json.JSONObject
import com.amresalehin.emregallery.ai.chat.*
import com.amresalehin.emregallery.ai.settings.*

/**
 * Unified custom API client façade.
 *
 * Delegates to focused internal modules in the same package:
 * - [CustomAiHttpSupport] (OkHttp timeouts, credential validation, custom headers, error extraction)
 * - [CustomAiProtocolAdapters] (OpenAI-compatible, Gemini native, and Anthropic native adapters)
 * - [CustomAiChatStreaming] (SSE streaming chat across all three protocols)
 * - [CustomAiToolChatStreaming] (tool-calling SSE streaming chat across all three protocols)
 * - [CustomAiEndpointDiscovery] (model listing and live text/vision capability probing)
 * - [CustomAiVisionMediaSupport] (EXIF/metadata prompts, JPEG encoding, and vision analysis)
 * - [CustomAiAnalysisJsonParser] (resilient JSON/truncated-JSON analysis response parsing)
 */
class CustomAiClient(
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    private val endpointDiscovery = CustomAiEndpointDiscovery(httpClient)
    private val chatStreaming = CustomAiChatStreaming(httpClient)
    private val toolChatStreaming = CustomAiToolChatStreaming(httpClient)

    internal interface ProtocolAdapter {
        val kind: ProtocolAdapterKind
        fun execute(
            httpClient: OkHttpClient,
            prompt: String,
            jpegBase64: String?,
            config: AiConfig,
            expectJson: Boolean,
            systemPrompt: String? = null
        ): String
    }

    suspend fun fetchAvailableModels(config: AiConfig): Result<List<String>> =
        endpointDiscovery.fetchAvailableModels(config = config)

    suspend fun testEndpointCapabilities(
        config: AiConfig
    ): Result<EndpointCapabilityReport> =
        endpointDiscovery.testEndpointCapabilities(config = config)

    suspend fun analyzeImage(
        context: Context,
        mediaUri: String,
        config: AiConfig,
        relativePathHint: String? = null
    ): Result<AiMediaAnalysis> =
        CustomAiVisionMediaSupport.analyzeImage(httpClient = httpClient, context = context, mediaUri = mediaUri, config = config, relativePathHint = relativePathHint)

    suspend fun askAboutImage(
        context: Context,
        mediaUri: String,
        question: String,
        config: AiConfig
    ): Result<String> =
        CustomAiVisionMediaSupport.askAboutImage(httpClient = httpClient, context = context, mediaUri = mediaUri, question = question, config = config)

    suspend fun extractMultimodalKnowledge(
        context: Context,
        mediaUri: String,
        isVideo: Boolean,
        prompt: String,
        config: AiConfig
    ): Result<String> =
        CustomAiVisionMediaSupport.extractMultimodalKnowledge(httpClient = httpClient, context = context, mediaUri = mediaUri, isVideo = isVideo, prompt = prompt, config = config)

    suspend fun streamChat(
        config: AiConfig,
        messages: List<AiChatMessage>,
        systemPrompt: String? = null,
        temperature: Double = 0.6,
        maxTokens: Int = 16384,
        onDelta: suspend (String) -> Unit
    ): Result<String> =
        chatStreaming.streamChat(config = config, messages = messages, systemPrompt = systemPrompt, temperature = temperature, maxTokens = maxTokens, onDelta = onDelta)

    suspend fun streamChatWithTools(
        config: AiConfig,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>,
        systemPrompt: String? = null,
        temperature: Double = 0.6,
        maxTokens: Int = 16384,
        onDelta: suspend (String) -> Unit
    ): Result<AiStreamTurnResult> =
        toolChatStreaming.streamChatWithTools(config = config, messages = messages, tools = tools, systemPrompt = systemPrompt, temperature = temperature, maxTokens = maxTokens, onDelta = onDelta)

    internal fun selectAdapter(
        rawBaseUrl: String,
        protocolOverride: String = "auto"
    ): ProtocolAdapter =
        CustomAiProtocolAdapters.selectAdapter(rawBaseUrl = rawBaseUrl, protocolOverride = protocolOverride)

    internal fun previewAnalysisPrompt(
        config: AiConfig,
        templateOverride: String = config.analysisPromptTemplate,
        outputRequirementsOverride: String = config.analysisOutputRequirements,
        finalPromptOverride: String = config.analysisFinalPromptOverride
    ): String =
        CustomAiVisionMediaSupport.previewAnalysisPrompt(config = config, templateOverride = templateOverride, outputRequirementsOverride = outputRequirementsOverride, finalPromptOverride = finalPromptOverride)

    internal fun buildAnalysisPrompt(
        template: String,
        mediaMetadata: AiPromptMediaMetadata = AiPromptMediaMetadata(),
        outputRequirements: String = AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS,
        includeMetadataContext: Boolean = true,
        includeFileName: Boolean = true,
        includeLocalPath: Boolean = true,
        includeDateTime: Boolean = true,
        includeLocation: Boolean = true,
        includePeople: Boolean = true,
        finalPromptOverride: String = ""
    ): String =
        CustomAiVisionMediaSupport.buildAnalysisPrompt(template = template, mediaMetadata = mediaMetadata, outputRequirements = outputRequirements, includeMetadataContext = includeMetadataContext, includeFileName = includeFileName, includeLocalPath = includeLocalPath, includeDateTime = includeDateTime, includeLocation = includeLocation, includePeople = includePeople, finalPromptOverride = finalPromptOverride)

    internal fun parseAnalysisJson(
        mediaUri: String,
        rawText: String,
        modelUsed: String
    ): AiMediaAnalysis =
        CustomAiAnalysisJsonParser.parseAnalysisJson(mediaUri = mediaUri, rawText = rawText, modelUsed = modelUsed)

    internal fun extractJsonObject(rawText: String): JSONObject =
        CustomAiAnalysisJsonParser.extractJsonObject(rawText = rawText)

    companion object {
        val shared: CustomAiClient by lazy { CustomAiClient() }

        internal fun parseCustomHeaders(raw: String): Map<String, String> =
            CustomAiHttpSupport.parseCustomHeaders(raw = raw)

        fun defaultHttpClient(): OkHttpClient =
            CustomAiHttpSupport.defaultHttpClient()

        internal fun parseAnalysisJson(
            mediaUri: String,
            rawText: String,
            modelUsed: String
        ): AiMediaAnalysis =
            CustomAiAnalysisJsonParser.parseAnalysisJson(mediaUri = mediaUri, rawText = rawText, modelUsed = modelUsed)

        internal fun extractJsonObject(rawText: String): JSONObject =
            CustomAiAnalysisJsonParser.extractJsonObject(rawText = rawText)
    }
}
