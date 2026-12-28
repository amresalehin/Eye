package com.amresalehin.emregallery.core.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** DataStore keys and JSON/legacy migration codecs for [AiPreferencesManager]. */
internal object AiPreferencesKeysAndCodec {
    val aiEnabledKey = booleanPreferencesKey("ai_enabled")
    val aiApiKeyKey = stringPreferencesKey("ai_api_key")
    val aiModelIdKey = stringPreferencesKey("ai_model_id")
    val aiBaseUrlKey = stringPreferencesKey("ai_custom_base_url")
    val aiProfilesKey = stringPreferencesKey("ai_provider_profiles_json")
    val aiActiveProfileIdKey = stringPreferencesKey("ai_active_provider_profile_id")
    val aiAutoApplyTagsKey = booleanPreferencesKey("ai_auto_apply_tags")
    val aiAutoOrganizeCollectionsKey = booleanPreferencesKey("ai_auto_organize_collections")
    val aiCustomPromptKey = stringPreferencesKey("ai_custom_prompt_instructions")
    val aiAnalysisPromptTemplateKey = stringPreferencesKey("ai_analysis_prompt_template")
    val aiAnalysisOutputRequirementsKey = stringPreferencesKey("ai_analysis_output_requirements")
    val aiAnalysisSystemPromptKey = stringPreferencesKey("ai_analysis_system_prompt")
    val aiAnalysisFinalPromptOverrideKey = stringPreferencesKey("ai_analysis_final_prompt_override")
    val aiBatchDelayMsKey = longPreferencesKey("ai_batch_delay_ms")
    val aiStrictLocalOnlyKey = booleanPreferencesKey("ai_strict_local_only")
    val aiFeatureAssignmentsKey = stringPreferencesKey("ai_feature_provider_assignments_json")
    val aiIncludeMetadataContextKey = booleanPreferencesKey("ai_include_metadata_context")
    val aiIncludeFileNameKey = booleanPreferencesKey("ai_include_file_name")
    val aiIncludeLocalPathKey = booleanPreferencesKey("ai_include_local_path")
    val aiIncludeDateTimeKey = booleanPreferencesKey("ai_include_date_time")
    val aiIncludeLocationKey = booleanPreferencesKey("ai_include_location")
    val aiIncludePeopleKey = booleanPreferencesKey("ai_include_people")
    val aiAnalysisTemperatureKey = floatPreferencesKey("ai_analysis_temperature")
    val aiAnalysisMaxTokensKey = intPreferencesKey("ai_analysis_max_tokens")
    val aiAnalysisTimeoutSecKey = intPreferencesKey("ai_analysis_timeout_sec")
    val aiAnalysisForceJsonModeKey = booleanPreferencesKey("ai_analysis_force_json_mode")
    val aiAnalysisImageMaxDimKey = intPreferencesKey("ai_analysis_image_max_dim")
    val aiAnalysisImageJpegQualityKey = intPreferencesKey("ai_analysis_image_jpeg_quality")

    /**
     * Profiles for a preferences snapshot. The legacy single-provider keys are only a migration
     * source: they are used when no profile list has ever been stored (or it is unreadable).
     * A stored, valid but *empty* list means the user deleted every provider, and must not be
     * "resurrected" from the legacy keys (which would also bring back an old API key).
     */
    fun storedProfilesOf(prefs: androidx.datastore.preferences.core.Preferences): List<AiProviderProfile> {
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

    fun profilesOf(context: Context, prefs: androidx.datastore.preferences.core.Preferences): List<AiProviderProfile> {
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

    fun encodeProfiles(profiles: List<AiProviderProfile>): String =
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

    fun resolveAnalysisPromptTemplate(
        storedTemplate: String?,
        legacyInstructions: String?
    ): String {
        if (storedTemplate.isNullOrBlank()) {
            return buildString {
                append(AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE)
                val extra = legacyInstructions.orEmpty().trim()
                if (extra.isNotBlank()) {
                    append("\n\nAdditional user instructions:\n")
                    append(extra)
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

    fun decodeFeatureAssignments(raw: String?): Map<AiFeatureSlot, String> {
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

    fun encodeFeatureAssignments(assignments: Map<AiFeatureSlot, String>): String =
        JSONObject().apply {
            assignments.forEach { (slot, providerId) ->
                if (providerId.isNotBlank()) put(slot.key, providerId.trim())
            }
        }.toString()
}
