package com.amresalehin.emregallery.core.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

internal fun isOllamaEndpoint(rawBaseUrl: String): Boolean =
    runCatching {
        val uri = URI(rawBaseUrl.trim())
        val host = uri.host.orEmpty().lowercase()
        uri.port == 11434 || host == "ollama" || host.endsWith(".ollama")
    }.getOrDefault(false)

internal fun isOnDeviceDeepReadEndpoint(rawBaseUrl: String): Boolean =
    com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(rawBaseUrl)

internal fun isLocalEndpoint(rawBaseUrl: String): Boolean =
    isOnDeviceDeepReadEndpoint(rawBaseUrl) || isOllamaEndpoint(rawBaseUrl) || runCatching {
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
    OCR_DEEP_READ("ocr_deep_read", "OCR & Deep Read"),
    VISUAL_GRAPH("visual_graph", "Graph"),
    SPEECH_TRANSCRIPTION("speech_transcription", "Speech");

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
            (apiKey.isNotBlank() || isOllamaEndpoint(baseUrl) || isOnDeviceDeepReadEndpoint(baseUrl)) &&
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
            (apiKey.isNotBlank() || isOllamaEndpoint(baseUrl) || isOnDeviceDeepReadEndpoint(baseUrl)) &&
            modelId.isNotBlank()

    val isConfigured: Boolean
        get() = enabled && hasCredentials

    val isLocalEndpoint: Boolean
        get() = isLocalEndpoint(baseUrl)

    val hasApiKey: Boolean
        get() = apiKey.isNotBlank()

    val endpointHost: String
        get() = if (isOnDeviceDeepReadEndpoint(baseUrl)) {
            "On-Device (llama.cpp)"
        } else {
            runCatching {
                URI(normalizedBaseUrl).host?.removePrefix("www.")
            }.getOrNull().orEmpty().ifBlank { normalizedBaseUrl }
        }
}

/**
 * Persists named custom API provider profiles and shared AI behavior preferences.
 * Existing single-provider settings are retained as a legacy profile on migration.
 */
class AiPreferencesManager(private val context: Context) {

    private val aiEnabledKey = booleanPreferencesKey("ai_enabled")
    private val aiApiKeyKey = stringPreferencesKey("ai_api_key")
    private val aiModelIdKey = stringPreferencesKey("ai_model_id")
    private val aiBaseUrlKey = stringPreferencesKey("ai_custom_base_url")
    private val aiProfilesKey = stringPreferencesKey("ai_provider_profiles_json")
    private val aiActiveProfileIdKey = stringPreferencesKey("ai_active_provider_profile_id")
    private val aiAutoApplyTagsKey = booleanPreferencesKey("ai_auto_apply_tags")
    private val aiAutoOrganizeCollectionsKey = booleanPreferencesKey("ai_auto_organize_collections")
    private val aiCustomPromptKey = stringPreferencesKey("ai_custom_prompt_instructions")
    private val aiAnalysisPromptTemplateKey = stringPreferencesKey("ai_analysis_prompt_template")
    private val aiAnalysisOutputRequirementsKey = stringPreferencesKey("ai_analysis_output_requirements")
    private val aiAnalysisSystemPromptKey = stringPreferencesKey("ai_analysis_system_prompt")
    private val aiAnalysisFinalPromptOverrideKey = stringPreferencesKey("ai_analysis_final_prompt_override")
    private val aiBatchDelayMsKey = longPreferencesKey("ai_batch_delay_ms")
    private val aiStrictLocalOnlyKey = booleanPreferencesKey("ai_strict_local_only")
    private val aiFeatureAssignmentsKey = stringPreferencesKey("ai_feature_provider_assignments_json")
    private val aiIncludeMetadataContextKey = booleanPreferencesKey("ai_include_metadata_context")
    private val aiIncludeFileNameKey = booleanPreferencesKey("ai_include_file_name")
    private val aiIncludeLocalPathKey = booleanPreferencesKey("ai_include_local_path")
    private val aiIncludeDateTimeKey = booleanPreferencesKey("ai_include_date_time")
    private val aiIncludeLocationKey = booleanPreferencesKey("ai_include_location")
    private val aiIncludePeopleKey = booleanPreferencesKey("ai_include_people")
    private val aiAnalysisTemperatureKey = floatPreferencesKey("ai_analysis_temperature")
    private val aiAnalysisMaxTokensKey = intPreferencesKey("ai_analysis_max_tokens")
    private val aiAnalysisTimeoutSecKey = intPreferencesKey("ai_analysis_timeout_sec")
    private val aiAnalysisForceJsonModeKey = booleanPreferencesKey("ai_analysis_force_json_mode")
    private val aiAnalysisImageMaxDimKey = intPreferencesKey("ai_analysis_image_max_dim")
    private val aiAnalysisImageJpegQualityKey = intPreferencesKey("ai_analysis_image_jpeg_quality")

    /**
     * Profiles for a preferences snapshot. The legacy single-provider keys are only a migration
     * source: they are used when no profile list has ever been stored (or it is unreadable).
     * A stored, valid but *empty* list means the user deleted every provider, and must not be
     * "resurrected" from the legacy keys (which would also bring back an old API key).
     */
    private fun storedProfilesOf(prefs: androidx.datastore.preferences.core.Preferences): List<AiProviderProfile> {
        val raw = prefs[aiProfilesKey]
        val profiles = if (raw.isNullOrBlank()) {
            listOfNotNull(legacyProfile(prefs))
        } else {
            decodeProfilesOrNull(raw) ?: listOfNotNull(legacyProfile(prefs))
        }
        // Ignore legacy records created by the retired built-in VLM pathway and any virtual on-device records.
        return profiles.filterNot {
            it.baseUrl.trim().startsWith("local://", ignoreCase = true) ||
                isOnDeviceDeepReadEndpoint(it.baseUrl)
        }
    }

    private fun profilesOf(prefs: androidx.datastore.preferences.core.Preferences): List<AiProviderProfile> {
        val stored = storedProfilesOf(prefs)
        val onDevice = runCatching {
            com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer.installedVisionProviderProfiles(context)
        }.getOrDefault(emptyList())
        return stored + onDevice
    }

    private fun decodeProfilesOrNull(raw: String): List<AiProviderProfile>? {
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").ifBlank { UUID.randomUUID().toString() }
                    val name = item.optString("name").ifBlank { "Provider ${index + 1}" }
                    add(
                        AiProviderProfile(
                            id = id,
                            name = name,
                            baseUrl = item.optString("baseUrl"),
                            apiKey = item.optString("apiKey"),
                            modelId = item.optString("modelId"),
                            protocolOverride = item.optString("protocolOverride", "auto").ifBlank { "auto" },
                            customHeadersJson = item.optString("customHeadersJson", "")
                        )
                    )
                }
            }
        }.getOrNull()
    }

    private fun encodeProfiles(profiles: List<AiProviderProfile>): String =
        JSONArray().apply {
            profiles.filterNot { isOnDeviceDeepReadEndpoint(it.baseUrl) }.forEach { profile ->
                put(
                    JSONObject().apply {
                        put("id", profile.id)
                        put("name", profile.name)
                        put("baseUrl", profile.baseUrl)
                        put("apiKey", profile.apiKey)
                        put("modelId", profile.modelId)
                        put("protocolOverride", profile.protocolOverride.ifBlank { "auto" })
                        if (profile.customHeadersJson.isNotBlank()) {
                            put("customHeadersJson", profile.customHeadersJson)
                        }
                    }
                )
            }
        }.toString()

    private fun legacyProfile(prefs: androidx.datastore.preferences.core.Preferences): AiProviderProfile? {
        val baseUrl = prefs[aiBaseUrlKey].orEmpty()
        val apiKey = prefs[aiApiKeyKey].orEmpty()
        val modelId = prefs[aiModelIdKey].orEmpty()
        if (baseUrl.isBlank() && apiKey.isBlank() && modelId.isBlank()) return null
        return AiProviderProfile(
            id = "legacy",
            name = "Default provider",
            baseUrl = baseUrl,
            apiKey = apiKey,
            modelId = modelId
        )
    }

    val providers: Flow<List<AiProviderProfile>> = context.galleryDataStore.data.map { prefs ->
        profilesOf(prefs)
    }.distinctUntilChanged()

    val activeProviderId: Flow<String> = context.galleryDataStore.data.map { prefs ->
        val profiles = profilesOf(prefs)
        prefs[aiActiveProfileIdKey]?.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.firstOrNull()?.id.orEmpty()
    }.distinctUntilChanged()

    private fun resolveAnalysisPromptTemplate(
        storedTemplate: String?,
        legacyInstructions: String?
    ): String {
        if (storedTemplate.isNullOrBlank()) {
            return buildString {
                append(AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE)
                val extra = legacyInstructions.orEmpty().trim()
                if (extra.isNotBlank()) {
                    append("\n\nAdditional user instructions:\n")
                    append(extra.take(500))
                }
            }
        }

        val legacyDefaults = listOf(
            AiConfig.LEGACY_METADATA_DEFAULT_ANALYSIS_PROMPT_TEMPLATE,
            AiConfig.LEGACY_METADATA_DEFAULT_ANALYSIS_PROMPT_TEMPLATE.trimEnd(),
            AiConfig.LEGACY_PREVIOUS_DEFAULT_ANALYSIS_PROMPT_TEMPLATE,
            AiConfig.LEGACY_UNBOUNDED_COLLECTION_ANALYSIS_PROMPT_TEMPLATE,
            AiConfig.LEGACY_SINGLE_COLLECTION_ANALYSIS_PROMPT_TEMPLATE
        )
        val matchedLegacyDefault = legacyDefaults.firstOrNull { storedTemplate.startsWith(it) }
        return if (matchedLegacyDefault != null) {
            AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE + storedTemplate.removePrefix(matchedLegacyDefault)
        } else {
            storedTemplate
        }
    }

    val aiConfig: Flow<AiConfig> = context.galleryDataStore.data.map { prefs ->
        val profiles = profilesOf(prefs)
        val selectedId = prefs[aiActiveProfileIdKey]
        val selected = profiles.firstOrNull { it.id == selectedId } ?: profiles.firstOrNull()
        AiConfig(
            enabled = prefs[aiEnabledKey] ?: true,
            baseUrl = selected?.baseUrl?.trim()?.trimEnd('/') ?: "",
            apiKey = selected?.apiKey?.trim() ?: "",
            modelId = selected?.modelId?.trim() ?: "",
            autoApplyTags = prefs[aiAutoApplyTagsKey] ?: true,
            autoOrganizeCollections = prefs[aiAutoOrganizeCollectionsKey] ?: true,
            customPromptInstructions = prefs[aiCustomPromptKey] ?: "",
            analysisPromptTemplate = resolveAnalysisPromptTemplate(
                storedTemplate = prefs[aiAnalysisPromptTemplateKey],
                legacyInstructions = prefs[aiCustomPromptKey]
            ),
            analysisOutputRequirements = prefs[aiAnalysisOutputRequirementsKey]
                ?.takeUnless { it.trim() == AiConfig.LEGACY_MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS.trim() }
                ?: AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS,
            analysisSystemPrompt = prefs[aiAnalysisSystemPromptKey]?.trim().orEmpty(),
            analysisFinalPromptOverride = prefs[aiAnalysisFinalPromptOverrideKey]?.trim().orEmpty(),
            batchDelayMs = (prefs[aiBatchDelayMsKey] ?: 500L).coerceAtLeast(0L),
            providerId = selected?.id ?: "legacy",
            providerName = selected?.name ?: "No provider selected",
            strictLocalOnly = prefs[aiStrictLocalOnlyKey] ?: false,
            protocolOverride = selected?.protocolOverride?.ifBlank { "auto" } ?: "auto",
            customHeadersJson = selected?.customHeadersJson.orEmpty(),
            includeMetadataContext = prefs[aiIncludeMetadataContextKey] ?: true,
            includeFileNameInPrompt = prefs[aiIncludeFileNameKey] ?: true,
            includeLocalPathInPrompt = prefs[aiIncludeLocalPathKey] ?: true,
            includeDateTimeInPrompt = prefs[aiIncludeDateTimeKey] ?: true,
            includeLocationInPrompt = prefs[aiIncludeLocationKey] ?: true,
            includePeopleInPrompt = prefs[aiIncludePeopleKey] ?: true,
            analysisTemperature = (prefs[aiAnalysisTemperatureKey] ?: 0.2f).coerceIn(0f, 2f),
            analysisMaxTokens = (prefs[aiAnalysisMaxTokensKey] ?: 4096).coerceIn(128, 65536),
            analysisRequestTimeoutSec = (prefs[aiAnalysisTimeoutSecKey] ?: 120).coerceIn(15, 600),
            analysisForceJsonMode = prefs[aiAnalysisForceJsonModeKey] ?: true,
            analysisImageMaxDimension = (prefs[aiAnalysisImageMaxDimKey] ?: 1024).coerceIn(384, 4096),
            analysisImageJpegQuality = (prefs[aiAnalysisImageJpegQualityKey] ?: 82).coerceIn(40, 100)
        )
    }.distinctUntilChanged()

    private fun decodeFeatureAssignments(raw: String?): Map<AiFeatureSlot, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            buildMap {
                AiFeatureSlot.entries.forEach { slot ->
                    val assigned = obj.optString(slot.key).trim()
                    if (assigned.isNotEmpty()) put(slot, assigned)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeFeatureAssignments(assignments: Map<AiFeatureSlot, String>): String =
        JSONObject().apply {
            assignments.forEach { (slot, providerId) ->
                if (providerId.isNotBlank()) put(slot.key, providerId.trim())
            }
        }.toString()

    val featureAssignments: Flow<Map<AiFeatureSlot, String>> = context.galleryDataStore.data.map { prefs ->
        val profiles = profilesOf(prefs)
        val validIds = profiles.map { it.id }.toSet()
        decodeFeatureAssignments(prefs[aiFeatureAssignmentsKey]).filterValues { it in validIds }
    }.distinctUntilChanged()

    fun configFor(slot: AiFeatureSlot): Flow<AiConfig> = context.galleryDataStore.data.map { prefs ->
        val profiles = profilesOf(prefs)
        val assignments = decodeFeatureAssignments(prefs[aiFeatureAssignmentsKey])
        val assignedId = assignments[slot]
            ?: if (slot == AiFeatureSlot.RESEARCH || slot == AiFeatureSlot.VISUAL_GRAPH || slot == AiFeatureSlot.SPEECH_TRANSCRIPTION) {
                assignments[AiFeatureSlot.ASK_EMRE]
            } else {
                null
            }
        val defaultId = prefs[aiActiveProfileIdKey]
        val selected = profiles.firstOrNull { it.id == assignedId }
            ?: profiles.firstOrNull { it.id == defaultId }
            ?: profiles.firstOrNull()
        AiConfig(
            enabled = prefs[aiEnabledKey] ?: true,
            baseUrl = selected?.baseUrl?.trim()?.trimEnd('/') ?: "",
            apiKey = selected?.apiKey?.trim() ?: "",
            modelId = selected?.modelId?.trim() ?: "",
            autoApplyTags = prefs[aiAutoApplyTagsKey] ?: true,
            autoOrganizeCollections = prefs[aiAutoOrganizeCollectionsKey] ?: true,
            customPromptInstructions = prefs[aiCustomPromptKey] ?: "",
            analysisPromptTemplate = resolveAnalysisPromptTemplate(
                storedTemplate = prefs[aiAnalysisPromptTemplateKey],
                legacyInstructions = prefs[aiCustomPromptKey]
            ),
            analysisOutputRequirements = prefs[aiAnalysisOutputRequirementsKey]
                ?.takeUnless { it.trim() == AiConfig.LEGACY_MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS.trim() }
                ?: AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS,
            analysisSystemPrompt = prefs[aiAnalysisSystemPromptKey]?.trim().orEmpty(),
            analysisFinalPromptOverride = prefs[aiAnalysisFinalPromptOverrideKey]?.trim().orEmpty(),
            batchDelayMs = (prefs[aiBatchDelayMsKey] ?: 500L).coerceAtLeast(0L),
            providerId = selected?.id ?: "legacy",
            providerName = selected?.name ?: "No provider selected",
            strictLocalOnly = prefs[aiStrictLocalOnlyKey] ?: false,
            protocolOverride = selected?.protocolOverride?.ifBlank { "auto" } ?: "auto",
            customHeadersJson = selected?.customHeadersJson.orEmpty(),
            includeMetadataContext = prefs[aiIncludeMetadataContextKey] ?: true,
            includeFileNameInPrompt = prefs[aiIncludeFileNameKey] ?: true,
            includeLocalPathInPrompt = prefs[aiIncludeLocalPathKey] ?: true,
            includeDateTimeInPrompt = prefs[aiIncludeDateTimeKey] ?: true,
            includeLocationInPrompt = prefs[aiIncludeLocationKey] ?: true,
            includePeopleInPrompt = prefs[aiIncludePeopleKey] ?: true,
            analysisTemperature = (prefs[aiAnalysisTemperatureKey] ?: 0.2f).coerceIn(0f, 2f),
            analysisMaxTokens = (prefs[aiAnalysisMaxTokensKey] ?: 4096).coerceIn(128, 65536),
            analysisRequestTimeoutSec = (prefs[aiAnalysisTimeoutSecKey] ?: 120).coerceIn(15, 600),
            analysisForceJsonMode = prefs[aiAnalysisForceJsonModeKey] ?: true,
            analysisImageMaxDimension = (prefs[aiAnalysisImageMaxDimKey] ?: 1024).coerceIn(384, 4096),
            analysisImageJpegQuality = (prefs[aiAnalysisImageJpegQualityKey] ?: 82).coerceIn(40, 100)
        )
    }.distinctUntilChanged()

    suspend fun currentConfig(): AiConfig = aiConfig.first()

    suspend fun currentConfigFor(slot: AiFeatureSlot): AiConfig = configFor(slot).first()

    suspend fun setFeatureProvider(slot: AiFeatureSlot, providerId: String?) {
        context.galleryDataStore.edit { prefs ->
            val current = decodeFeatureAssignments(prefs[aiFeatureAssignmentsKey]).toMutableMap()
            val cleanId = providerId?.trim().orEmpty()
            if (cleanId.isEmpty()) {
                current.remove(slot)
            } else {
                val profiles = profilesOf(prefs)
                require(profiles.any { it.id == cleanId }) { "Provider not found." }
                current[slot] = cleanId
            }
            prefs[aiFeatureAssignmentsKey] = encodeFeatureAssignments(current)
        }
    }

    suspend fun addProvider(name: String): String {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Enter a provider name." }
        val id = UUID.randomUUID().toString()
        context.galleryDataStore.edit { prefs ->
            val profiles = storedProfilesOf(prefs).toMutableList()
            profiles.add(AiProviderProfile(id = id, name = cleanName))
            prefs[aiProfilesKey] = encodeProfiles(profiles)
            prefs[aiActiveProfileIdKey] = id
        }
        return id
    }

    suspend fun selectProvider(id: String) {
        context.galleryDataStore.edit { prefs ->
            val profiles = profilesOf(prefs)
            require(profiles.any { it.id == id }) { "Provider not found." }
            prefs[aiActiveProfileIdKey] = id
        }
    }

    suspend fun renameProvider(id: String, name: String) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Enter a provider name." }
        context.galleryDataStore.edit { prefs ->
            val profiles = storedProfilesOf(prefs)
            val index = profiles.indexOfFirst { it.id == id }
            require(index >= 0) { "Provider not found." }
            prefs[aiProfilesKey] = encodeProfiles(profiles.toMutableList().also {
                it[index] = it[index].copy(name = cleanName)
            })
        }
    }

    suspend fun deleteProvider(id: String) {
        context.galleryDataStore.edit { prefs ->
            val profiles = storedProfilesOf(prefs).filterNot { it.id == id }
            prefs[aiProfilesKey] = encodeProfiles(profiles)
            if (prefs[aiActiveProfileIdKey] == id) {
                prefs[aiActiveProfileIdKey] = profiles.firstOrNull()?.id.orEmpty()
            }
            val cleanedAssignments = decodeFeatureAssignments(prefs[aiFeatureAssignmentsKey])
                .filterValues { it != id }
            prefs[aiFeatureAssignmentsKey] = encodeFeatureAssignments(cleanedAssignments)
            if (profiles.isEmpty()) {
                prefs.remove(aiBaseUrlKey)
                prefs.remove(aiApiKeyKey)
                prefs.remove(aiModelIdKey)
            }
        }
    }

    suspend fun setEnabled(enabled: Boolean) {
        context.galleryDataStore.edit { it[aiEnabledKey] = enabled }
    }

    suspend fun setBaseUrl(baseUrl: String) {
        val config = currentConfig()
        saveEndpointConfig(baseUrl, config.apiKey, config.modelId)
    }

    suspend fun setApiKey(apiKey: String) {
        val config = currentConfig()
        saveEndpointConfig(config.baseUrl, apiKey, config.modelId)
    }

    suspend fun setModelId(modelId: String) {
        val config = currentConfig()
        saveEndpointConfig(config.baseUrl, config.apiKey, modelId)
    }

    suspend fun saveProviderConfig(
        providerId: String,
        name: String,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        protocolOverride: String = "auto",
        customHeadersJson: String = ""
    ): String {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Enter a provider name." }
        require(baseUrl.isNotBlank() && (apiKey.isNotBlank() || isOllamaEndpoint(baseUrl)) && modelId.isNotBlank()) {
            "Complete the endpoint and model; enter an API key unless this is an Ollama endpoint."
        }
        var savedId = providerId
        context.galleryDataStore.edit { prefs ->
            val profiles = storedProfilesOf(prefs).toMutableList()
            var index = profiles.indexOfFirst { it.id == savedId }
            if (index < 0) {
                savedId = UUID.randomUUID().toString()
                index = -1
            }
            val updated = AiProviderProfile(
                id = savedId,
                name = cleanName,
                baseUrl = baseUrl.trim().trimEnd('/'),
                apiKey = apiKey.trim(),
                modelId = modelId.trim(),
                protocolOverride = protocolOverride.trim().lowercase().ifBlank { "auto" },
                customHeadersJson = customHeadersJson.trim()
            )
            if (index >= 0) profiles[index] = updated else profiles.add(updated)
            prefs[aiProfilesKey] = encodeProfiles(profiles)
            val currentActiveId = prefs[aiActiveProfileIdKey]
            if (currentActiveId.isNullOrBlank() || profiles.none { it.id == currentActiveId }) {
                prefs[aiActiveProfileIdKey] = savedId
            }
            // Keep legacy values synchronized for downgrade compatibility.
            prefs[aiBaseUrlKey] = updated.baseUrl
            prefs[aiApiKeyKey] = updated.apiKey
            prefs[aiModelIdKey] = updated.modelId
        }
        return savedId
    }

    suspend fun saveEndpointConfig(baseUrl: String, apiKey: String, modelId: String) {
        val current = currentConfig()
        saveProviderConfig(current.providerId, current.providerName, baseUrl, apiKey, modelId)
    }

    suspend fun setAutoApplyTags(enabled: Boolean) {
        context.galleryDataStore.edit { it[aiAutoApplyTagsKey] = enabled }
    }

    suspend fun setAutoOrganizeCollections(enabled: Boolean) {
        context.galleryDataStore.edit { it[aiAutoOrganizeCollectionsKey] = enabled }
    }

    suspend fun setCustomPromptInstructions(instructions: String) {
        context.galleryDataStore.edit { it[aiCustomPromptKey] = instructions.trim() }
    }

    suspend fun setAnalysisPromptTemplate(template: String) {
        context.galleryDataStore.edit { it[aiAnalysisPromptTemplateKey] = template }
    }

    suspend fun setAnalysisOutputRequirements(requirements: String) {
        context.galleryDataStore.edit { it[aiAnalysisOutputRequirementsKey] = requirements }
    }

    suspend fun setAnalysisSystemPrompt(prompt: String) {
        val trimmed = prompt.trim()
        context.galleryDataStore.edit { prefs ->
            if (trimmed.isEmpty()) prefs.remove(aiAnalysisSystemPromptKey)
            else prefs[aiAnalysisSystemPromptKey] = trimmed
        }
    }

    suspend fun setAnalysisFinalPromptOverride(prompt: String) {
        val trimmed = prompt.trim()
        context.galleryDataStore.edit { prefs ->
            if (trimmed.isEmpty()) prefs.remove(aiAnalysisFinalPromptOverrideKey)
            else prefs[aiAnalysisFinalPromptOverrideKey] = trimmed
        }
    }

    suspend fun setBatchDelayMs(delayMs: Long) {
        context.galleryDataStore.edit { it[aiBatchDelayMsKey] = delayMs.coerceAtLeast(0L) }
    }

    suspend fun setStrictLocalOnly(strict: Boolean) {
        context.galleryDataStore.edit { it[aiStrictLocalOnlyKey] = strict }
    }

    suspend fun setMediaAnalysisPrivacy(
        includeMetadataContext: Boolean,
        includeFileName: Boolean,
        includeLocalPath: Boolean,
        includeDateTime: Boolean,
        includeLocation: Boolean,
        includePeople: Boolean
    ) {
        context.galleryDataStore.edit { prefs ->
            prefs[aiIncludeMetadataContextKey] = includeMetadataContext
            prefs[aiIncludeFileNameKey] = includeFileName
            prefs[aiIncludeLocalPathKey] = includeLocalPath
            prefs[aiIncludeDateTimeKey] = includeDateTime
            prefs[aiIncludeLocationKey] = includeLocation
            prefs[aiIncludePeopleKey] = includePeople
        }
    }

    suspend fun setMediaAnalysisRequestParams(
        temperature: Float,
        maxTokens: Int,
        timeoutSec: Int,
        forceJsonMode: Boolean,
        imageMaxDimension: Int,
        imageJpegQuality: Int
    ) {
        context.galleryDataStore.edit { prefs ->
            prefs[aiAnalysisTemperatureKey] = temperature.coerceIn(0f, 2f)
            prefs[aiAnalysisMaxTokensKey] = maxTokens.coerceIn(128, 65536)
            prefs[aiAnalysisTimeoutSecKey] = timeoutSec.coerceIn(15, 600)
            prefs[aiAnalysisForceJsonModeKey] = forceJsonMode
            prefs[aiAnalysisImageMaxDimKey] = imageMaxDimension.coerceIn(384, 4096)
            prefs[aiAnalysisImageJpegQualityKey] = imageJpegQuality.coerceIn(40, 100)
        }
    }

}
