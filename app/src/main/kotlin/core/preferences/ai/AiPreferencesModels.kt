package com.amresalehin.emre.core.preferences

import java.net.URI
import java.util.UUID

internal fun isOllamaEndpoint(rawBaseUrl: String): Boolean =
    runCatching {
        val uri = URI(rawBaseUrl.trim())
        val host = uri.host.orEmpty().lowercase()
        uri.port == 11434 || host == "ollama" || host.endsWith(".ollama")
    }.getOrDefault(false)

internal fun isOnDeviceVlmOcrEndpoint(rawBaseUrl: String): Boolean =
    com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(rawBaseUrl)

internal fun isLocalEndpoint(rawBaseUrl: String): Boolean =
    isOnDeviceVlmOcrEndpoint(rawBaseUrl) || isOllamaEndpoint(rawBaseUrl) || runCatching {
        val host = URI(rawBaseUrl.trim()).host.orEmpty().lowercase()
        host == "localhost" ||
            host == "127.0.0.1" ||
            host == "::1" ||
            host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            host.endsWith(".local")
    }.getOrDefault(false)

enum class AiFeatureSlot(val key: String, val label: String) {
    MEDIA_ANALYSIS("media_analysis", "Media Analysis"),
    ASK_EMRE("ask_emre", "Ask Emre"),
    RESEARCH("research", "Research"),
    BOOKMARKS("bookmarks", "Bookmarks"),
    OCR_VLM("ocr_deep_read", "Text Recognition (OCR)"),
    VISUAL_GRAPH("visual_graph", "Connections"),
    SPEECH_TRANSCRIPTION("speech_transcription", "Speech"),
    AI_LOCATION("ai_location", "AI Location");

    companion object {
        fun fromKey(raw: String?): AiFeatureSlot? =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) }
    }
}

data class AiProviderProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String = "",
    val apiKey: String = "",
    val modelId: String = "",
    val protocolOverride: String = "auto",
    val customHeadersJson: String = ""
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() &&
            (apiKey.isNotBlank() || isOllamaEndpoint(baseUrl) || isOnDeviceVlmOcrEndpoint(baseUrl)) &&
            modelId.isNotBlank()
}

data class AiConfig(
    val enabled: Boolean = true,
    val baseUrl: String = "",
    val apiKey: String = "",
    val modelId: String = "",
    val autoApplyTags: Boolean = true,
    val autoOrganizeCollections: Boolean = true,
    val customPromptInstructions: String = "",
    val analysisPromptTemplate: String = DEFAULT_ANALYSIS_PROMPT_TEMPLATE,
    val analysisOutputRequirements: String = MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS,
    val analysisSystemPrompt: String = "",
    val analysisFinalPromptOverride: String = "",
    val batchDelayMs: Long = 500L,
    val providerId: String = "legacy",
    val providerName: String = "Default provider",
    val strictLocalOnly: Boolean = false,
    val protocolOverride: String = "auto",
    val customHeadersJson: String = "",
    val includeMetadataContext: Boolean = true,
    val includeFileNameInPrompt: Boolean = true,
    val includeLocalPathInPrompt: Boolean = true,
    val includeDateTimeInPrompt: Boolean = true,
    val includeLocationInPrompt: Boolean = true,
    val includePeopleInPrompt: Boolean = true,
    val analysisTemperature: Float = 0.2f,
    val analysisMaxTokens: Int = 4096,
    val analysisRequestTimeoutSec: Int = 120,
    val analysisForceJsonMode: Boolean = true,
    val analysisImageMaxDimension: Int = 1024,
    val analysisImageJpegQuality: Int = 82
) {
    companion object {
        const val MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS = ""

        const val LEGACY_MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS = """Mandatory output requirements:
Return the collections key as an array of strings, never as a single collection string.
Generate 1–3 distinct collections that genuinely and meaningfully apply to this image; avoid redundant variations.
Make collections context-aware, using a combination of broad, general categories and specific groupings where appropriate.
Return an empty collections array only when no meaningful collection can be identified.
Format every tag in Title Case, preserving standard acronyms and established brand casing.
Format every collection name in Title Case; keep short connecting words lowercase and preserve standard acronyms and established brand casing.
Keep tags relevant to the visual content of the image.
Write a detailed description of the image.
Do not return a separate details field; keep useful facts in the description."""

        const val DEFAULT_ANALYSIS_PROMPT_TEMPLATE = """Discuss about this image for me in detail. Write a detailed essay on each lines and findings.
Return ONLY a valid JSON object with this exact schema:
{
  "title": "",
  "description": "",
  "tags": [],
  "collections": []
}
- Try to understand its context, background, true meaning and significances. 
- Generate a single line Title that details the image precisely.
- Generate 5 to 10 tags in that covers broad to granular details.
- Write a detailed discussion of the image. Do not just merely describe the image. Do not just describe visual components also try to figure out essence of the image. Use the media metadata context appended to this prompt. Do not summarize any line or information. Return long discussions and essay. 
- Generate 1-3 broad collections that genuinely and meaningfully applies to this image.
- Format every collection name in Title Case; keep short connecting words lowercase and preserve standard acronyms and established brand casing.
- Make the collection context aware. Prefer collection names that covers broad, generic, catch-all categories.
- Search online for relevant information from image and attached metadata to be more specific. If it is any educational or academics related image, discuss each line one by one, so nothing is missed."""

        const val LEGACY_METADATA_DEFAULT_ANALYSIS_PROMPT_TEMPLATE = """Analyze this image for an media organizer app.
Return ONLY a valid JSON object with this exact schema:
{
  "title": "",
  "description": "",
  "tags": [],
  "collections": []
}
Rules:
- Generate a single line Title that details the image precisely.
- Generate 5 to 10 tags in Title Case that covers broad to granular details.
- Write a detailed description of the image.
- Format every tag in Title Case, preserving standard acronyms and established brand casing.
- Generate 1-3 distinct collection that genuinely and meaningfully applies to this image. Do not create redundant variations of the same collection.
- Format every collection name in Title Case; keep short connecting words lowercase and preserve standard acronyms and established brand casing.
- Make the collection context aware. Prefer collection names that covered both broad, generic, catch-all categories and also specific context aware.
- Return an empty collections array only when no meaningful collection can be identified.
- Use the verified media metadata context appended to this prompt when it is relevant to the image. Never invent missing metadata or treat a filename, folder, location, date, or person name as something visibly present in the image.
"""

        const val LEGACY_PREVIOUS_DEFAULT_ANALYSIS_PROMPT_TEMPLATE = """Analyze this image for a media organizer app.
Return ONLY a valid JSON object with this exact schema:
{
  "title": "",
  "description": "",
  "tags": [],
  "collections": []
}
Rules:
- Generate 5 to 10 tags in Title Case, covering broad to granular details.
- Write a detailed description of the image.
- Format every tag in Title Case, preserving standard acronyms and established brand casing.
- Generate 1–3 distinct collections that genuinely and meaningfully apply to this image. Do not create redundant variations of the same collection.
- Format every collection name in Title Case; keep short connecting words lowercase and preserve standard acronyms and established brand casing.
- Make collections context-aware. Prefer a combination of broad, general categories and specific, context-aware groupings where appropriate.
- Return an empty collections array only when no meaningful collection can be identified.
"""

        const val LEGACY_UNBOUNDED_COLLECTION_ANALYSIS_PROMPT_TEMPLATE = """Analyze this image or screenshot for a smart photo and screenshot organizer.
Return ONLY a valid JSON object with this exact schema:
{
  "title": "",
  "description": "",
  "tags": [],
  "collections": []
}
Rules:
- Generate 3 to 7 concise, searchable tags in Title Case that describe concrete subjects, topics, entities, actions, and details visible in this specific image. Avoid vague filler tags.
- Write a concise 1–2 sentence description that summarizes the image and naturally includes important legible facts when useful.
- Format every tag in Title Case, preserving standard acronyms and established brand casing.
- Format every collection name in Title Case; keep short connecting words lowercase and preserve standard acronyms and established brand casing.
- Generate every distinct collection that genuinely and meaningfully applies to this image. There is no fixed maximum number of collections; do not stop after one or a small preset number.
- Make each collection granular and specific to the actual subject matter and context. Prefer precise multi-word collection names over broad, generic, catch-all categories.
- Collections are semantic groupings, not a short list of broad media types. Derive them from the image and OCR content rather than from a preset taxonomy.
- Do not choose from, imitate, or expect a supplied list of existing collection names. Generate the most accurate names independently for this image.
- Do not create redundant variations of the same collection, and do not infer details that are not supported by the image.
- Return an empty collections array only when no meaningful collection can be identified.
"""

        const val LEGACY_SINGLE_COLLECTION_ANALYSIS_PROMPT_TEMPLATE = """Analyze this image or screenshot for a smart photo & screenshot organizer.
Return ONLY a valid JSON object with this exact schema:
{
  "title": "Short 2-5 word descriptive title",
  "description": "Clear 1-2 sentence summary of the visual content, scene, app/UI, or subject.",
  "tags": ["tag1", "tag2", "tag3"],
  "collection": "Single concise collection name"
}
Rules:
- Provide 3 to 7 concise, lowercase, searchable tags (1-2 words each, no # prefix).
- Include important legible facts naturally in the description instead of returning a separate details field.
- Choose a clean collection name such as Receipts, Documents, Code, Chats, Notes, Travel, Food, Shopping, Design, Memes, Nature, People, or Devices.
- Prefer reusing one of the existing collections below when it fits well.

Existing collections:
{{existing_collections}}
"""
    }

    val normalizedBaseUrl: String
        get() {
            val base = baseUrl.trim().trimEnd('/')
            val uri = runCatching { URI(base) }.getOrNull()
            return if (base.isNotBlank() && isOllamaEndpoint(base) && uri?.path.isNullOrBlank()) {
                "$base/v1"
            } else {
                base
            }
        }

    val hasCredentials: Boolean
        get() = normalizedBaseUrl.isNotBlank() &&
            (apiKey.isNotBlank() || isOllamaEndpoint(baseUrl) || isOnDeviceVlmOcrEndpoint(baseUrl)) &&
            modelId.isNotBlank()

    val isConfigured: Boolean
        get() = enabled && hasCredentials

    val isLocalEndpoint: Boolean
        get() = isLocalEndpoint(baseUrl)

    val hasApiKey: Boolean
        get() = apiKey.isNotBlank()

    val endpointHost: String
        get() = if (isOnDeviceVlmOcrEndpoint(baseUrl)) {
            "On-Device (llama.cpp)"
        } else {
            runCatching {
                URI(normalizedBaseUrl).host?.removePrefix("www.")
            }.getOrNull().orEmpty().ifBlank { normalizedBaseUrl }
        }
}
