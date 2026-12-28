package com.amresalehin.emregallery.core.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow
import java.util.UUID

/** Manages AI provider profiles, per-feature provider assignments, and resolved [AiConfig] flows. */
internal class AiProviderProfilesStore(private val context: Context) {
    val providers: Flow<List<AiProviderProfile>> = context.galleryDataStore.data.map { prefs ->
        AiPreferencesKeysAndCodec.profilesOf(context, prefs)
    }.distinctUntilChanged()

    val activeProviderId: Flow<String> = context.galleryDataStore.data.map { prefs ->
        val profiles = AiPreferencesKeysAndCodec.profilesOf(context, prefs)
        prefs[AiPreferencesKeysAndCodec.aiActiveProfileIdKey]?.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.firstOrNull()?.id.orEmpty()
    }.distinctUntilChanged()

    val aiConfig: Flow<AiConfig> = context.galleryDataStore.data.map { prefs ->
        val profiles = AiPreferencesKeysAndCodec.profilesOf(context, prefs)
        val selectedId = prefs[AiPreferencesKeysAndCodec.aiActiveProfileIdKey]
        val selected = profiles.firstOrNull { it.id == selectedId } ?: profiles.firstOrNull()
        AiConfig(
            enabled = prefs[AiPreferencesKeysAndCodec.aiEnabledKey] ?: true,
            baseUrl = selected?.baseUrl?.trim()?.trimEnd('/') ?: "",
            apiKey = selected?.apiKey?.trim() ?: "",
            modelId = selected?.modelId?.trim() ?: "",
            autoApplyTags = prefs[AiPreferencesKeysAndCodec.aiAutoApplyTagsKey] ?: true,
            autoOrganizeCollections = prefs[AiPreferencesKeysAndCodec.aiAutoOrganizeCollectionsKey] ?: true,
            customPromptInstructions = prefs[AiPreferencesKeysAndCodec.aiCustomPromptKey] ?: "",
            analysisPromptTemplate = AiPreferencesKeysAndCodec.resolveAnalysisPromptTemplate(
                storedTemplate = prefs[AiPreferencesKeysAndCodec.aiAnalysisPromptTemplateKey],
                legacyInstructions = prefs[AiPreferencesKeysAndCodec.aiCustomPromptKey]
            ),
            analysisOutputRequirements = prefs[AiPreferencesKeysAndCodec.aiAnalysisOutputRequirementsKey]
                ?.takeUnless { it.trim() == AiConfig.LEGACY_MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS.trim() }
                ?: AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS,
            analysisSystemPrompt = prefs[AiPreferencesKeysAndCodec.aiAnalysisSystemPromptKey]?.trim().orEmpty(),
            analysisFinalPromptOverride = prefs[AiPreferencesKeysAndCodec.aiAnalysisFinalPromptOverrideKey]?.trim().orEmpty(),
            batchDelayMs = (prefs[AiPreferencesKeysAndCodec.aiBatchDelayMsKey] ?: 500L).coerceAtLeast(0L),
            providerId = selected?.id ?: "legacy",
            providerName = selected?.name ?: "No provider selected",
            strictLocalOnly = prefs[AiPreferencesKeysAndCodec.aiStrictLocalOnlyKey] ?: false,
            protocolOverride = selected?.protocolOverride?.ifBlank { "auto" } ?: "auto",
            customHeadersJson = selected?.customHeadersJson.orEmpty(),
            includeMetadataContext = prefs[AiPreferencesKeysAndCodec.aiIncludeMetadataContextKey] ?: true,
            includeFileNameInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludeFileNameKey] ?: true,
            includeLocalPathInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludeLocalPathKey] ?: true,
            includeDateTimeInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludeDateTimeKey] ?: true,
            includeLocationInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludeLocationKey] ?: true,
            includePeopleInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludePeopleKey] ?: true,
            analysisTemperature = (prefs[AiPreferencesKeysAndCodec.aiAnalysisTemperatureKey] ?: 0.2f).coerceIn(0f, 2f),
            analysisMaxTokens = (prefs[AiPreferencesKeysAndCodec.aiAnalysisMaxTokensKey] ?: 4096).coerceIn(128, 65536),
            analysisRequestTimeoutSec = (prefs[AiPreferencesKeysAndCodec.aiAnalysisTimeoutSecKey] ?: 120).coerceIn(15, 600),
            analysisForceJsonMode = prefs[AiPreferencesKeysAndCodec.aiAnalysisForceJsonModeKey] ?: true,
            analysisImageMaxDimension = (prefs[AiPreferencesKeysAndCodec.aiAnalysisImageMaxDimKey] ?: 1024).coerceIn(384, 4096),
            analysisImageJpegQuality = (prefs[AiPreferencesKeysAndCodec.aiAnalysisImageJpegQualityKey] ?: 82).coerceIn(40, 100)
        )
    }.distinctUntilChanged()

    val featureAssignments: Flow<Map<AiFeatureSlot, String>> = context.galleryDataStore.data.map { prefs ->
        val profiles = AiPreferencesKeysAndCodec.profilesOf(context, prefs)
        val validIds = profiles.map { it.id }.toSet()
        AiPreferencesKeysAndCodec.decodeFeatureAssignments(prefs[AiPreferencesKeysAndCodec.aiFeatureAssignmentsKey]).filterValues { it in validIds }
    }.distinctUntilChanged()

    fun configFor(slot: AiFeatureSlot): Flow<AiConfig> = context.galleryDataStore.data.map { prefs ->
        val profiles = AiPreferencesKeysAndCodec.profilesOf(context, prefs)
        val assignments = AiPreferencesKeysAndCodec.decodeFeatureAssignments(prefs[AiPreferencesKeysAndCodec.aiFeatureAssignmentsKey])
        // Each feature slot resolves strictly independently: explicit slot assignment -> global default -> first profile.
        val assignedId = assignments[slot]
        val defaultId = prefs[AiPreferencesKeysAndCodec.aiActiveProfileIdKey]
        val selected = profiles.firstOrNull { it.id == assignedId }
            ?: profiles.firstOrNull { it.id == defaultId }
            ?: profiles.firstOrNull()
        AiConfig(
            enabled = prefs[AiPreferencesKeysAndCodec.aiEnabledKey] ?: true,
            baseUrl = selected?.baseUrl?.trim()?.trimEnd('/') ?: "",
            apiKey = selected?.apiKey?.trim() ?: "",
            modelId = selected?.modelId?.trim() ?: "",
            autoApplyTags = prefs[AiPreferencesKeysAndCodec.aiAutoApplyTagsKey] ?: true,
            autoOrganizeCollections = prefs[AiPreferencesKeysAndCodec.aiAutoOrganizeCollectionsKey] ?: true,
            customPromptInstructions = prefs[AiPreferencesKeysAndCodec.aiCustomPromptKey] ?: "",
            analysisPromptTemplate = AiPreferencesKeysAndCodec.resolveAnalysisPromptTemplate(
                storedTemplate = prefs[AiPreferencesKeysAndCodec.aiAnalysisPromptTemplateKey],
                legacyInstructions = prefs[AiPreferencesKeysAndCodec.aiCustomPromptKey]
            ),
            analysisOutputRequirements = prefs[AiPreferencesKeysAndCodec.aiAnalysisOutputRequirementsKey]
                ?.takeUnless { it.trim() == AiConfig.LEGACY_MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS.trim() }
                ?: AiConfig.MANDATORY_ANALYSIS_OUTPUT_REQUIREMENTS,
            analysisSystemPrompt = prefs[AiPreferencesKeysAndCodec.aiAnalysisSystemPromptKey]?.trim().orEmpty(),
            analysisFinalPromptOverride = prefs[AiPreferencesKeysAndCodec.aiAnalysisFinalPromptOverrideKey]?.trim().orEmpty(),
            batchDelayMs = (prefs[AiPreferencesKeysAndCodec.aiBatchDelayMsKey] ?: 500L).coerceAtLeast(0L),
            providerId = selected?.id ?: "legacy",
            providerName = selected?.name ?: "No provider selected",
            strictLocalOnly = prefs[AiPreferencesKeysAndCodec.aiStrictLocalOnlyKey] ?: false,
            protocolOverride = selected?.protocolOverride?.ifBlank { "auto" } ?: "auto",
            customHeadersJson = selected?.customHeadersJson.orEmpty(),
            includeMetadataContext = prefs[AiPreferencesKeysAndCodec.aiIncludeMetadataContextKey] ?: true,
            includeFileNameInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludeFileNameKey] ?: true,
            includeLocalPathInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludeLocalPathKey] ?: true,
            includeDateTimeInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludeDateTimeKey] ?: true,
            includeLocationInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludeLocationKey] ?: true,
            includePeopleInPrompt = prefs[AiPreferencesKeysAndCodec.aiIncludePeopleKey] ?: true,
            analysisTemperature = (prefs[AiPreferencesKeysAndCodec.aiAnalysisTemperatureKey] ?: 0.2f).coerceIn(0f, 2f),
            analysisMaxTokens = (prefs[AiPreferencesKeysAndCodec.aiAnalysisMaxTokensKey] ?: 4096).coerceIn(128, 65536),
            analysisRequestTimeoutSec = (prefs[AiPreferencesKeysAndCodec.aiAnalysisTimeoutSecKey] ?: 120).coerceIn(15, 600),
            analysisForceJsonMode = prefs[AiPreferencesKeysAndCodec.aiAnalysisForceJsonModeKey] ?: true,
            analysisImageMaxDimension = (prefs[AiPreferencesKeysAndCodec.aiAnalysisImageMaxDimKey] ?: 1024).coerceIn(384, 4096),
            analysisImageJpegQuality = (prefs[AiPreferencesKeysAndCodec.aiAnalysisImageJpegQualityKey] ?: 82).coerceIn(40, 100)
        )
    }.distinctUntilChanged()

    suspend fun currentConfig(): AiConfig = aiConfig.first()

    suspend fun currentConfigFor(slot: AiFeatureSlot): AiConfig = configFor(slot).first()

    suspend fun setFeatureProvider(slot: AiFeatureSlot, providerId: String?) {
        context.galleryDataStore.edit { prefs ->
            val current = AiPreferencesKeysAndCodec.decodeFeatureAssignments(prefs[AiPreferencesKeysAndCodec.aiFeatureAssignmentsKey]).toMutableMap()
            val cleanId = providerId?.trim().orEmpty()
            if (cleanId.isEmpty()) {
                current.remove(slot)
            } else {
                val profiles = AiPreferencesKeysAndCodec.profilesOf(context, prefs)
                require(profiles.any { it.id == cleanId }) { "Provider not found." }
                current[slot] = cleanId
            }
            prefs[AiPreferencesKeysAndCodec.aiFeatureAssignmentsKey] = AiPreferencesKeysAndCodec.encodeFeatureAssignments(current)
        }
    }

    suspend fun addProvider(name: String): String {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Enter a provider name." }
        val id = UUID.randomUUID().toString()
        context.galleryDataStore.edit { prefs ->
            val profiles = AiPreferencesKeysAndCodec.storedProfilesOf(prefs).toMutableList()
            profiles.add(AiProviderProfile(id = id, name = cleanName))
            prefs[AiPreferencesKeysAndCodec.aiProfilesKey] = AiPreferencesKeysAndCodec.encodeProfiles(profiles)
            prefs[AiPreferencesKeysAndCodec.aiActiveProfileIdKey] = id
        }
        return id
    }

    suspend fun selectProvider(id: String) {
        context.galleryDataStore.edit { prefs ->
            val profiles = AiPreferencesKeysAndCodec.profilesOf(context, prefs)
            require(profiles.any { it.id == id }) { "Provider not found." }
            prefs[AiPreferencesKeysAndCodec.aiActiveProfileIdKey] = id
        }
    }

    suspend fun renameProvider(id: String, name: String) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Enter a provider name." }
        context.galleryDataStore.edit { prefs ->
            val profiles = AiPreferencesKeysAndCodec.storedProfilesOf(prefs)
            val index = profiles.indexOfFirst { it.id == id }
            require(index >= 0) { "Provider not found." }
            prefs[AiPreferencesKeysAndCodec.aiProfilesKey] = AiPreferencesKeysAndCodec.encodeProfiles(profiles.toMutableList().also {
                it[index] = it[index].copy(name = cleanName)
            })
        }
    }

    suspend fun deleteProvider(id: String) {
        context.galleryDataStore.edit { prefs ->
            val profiles = AiPreferencesKeysAndCodec.storedProfilesOf(prefs).filterNot { it.id == id }
            prefs[AiPreferencesKeysAndCodec.aiProfilesKey] = AiPreferencesKeysAndCodec.encodeProfiles(profiles)
            if (prefs[AiPreferencesKeysAndCodec.aiActiveProfileIdKey] == id) {
                prefs[AiPreferencesKeysAndCodec.aiActiveProfileIdKey] = profiles.firstOrNull()?.id.orEmpty()
            }
            val cleanedAssignments = AiPreferencesKeysAndCodec.decodeFeatureAssignments(prefs[AiPreferencesKeysAndCodec.aiFeatureAssignmentsKey])
                .filterValues { it != id }
            prefs[AiPreferencesKeysAndCodec.aiFeatureAssignmentsKey] = AiPreferencesKeysAndCodec.encodeFeatureAssignments(cleanedAssignments)
            if (profiles.isEmpty()) {
                prefs.remove(AiPreferencesKeysAndCodec.aiBaseUrlKey)
                prefs.remove(AiPreferencesKeysAndCodec.aiApiKeyKey)
                prefs.remove(AiPreferencesKeysAndCodec.aiModelIdKey)
            }
        }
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
            val profiles = AiPreferencesKeysAndCodec.storedProfilesOf(prefs).toMutableList()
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
            prefs[AiPreferencesKeysAndCodec.aiProfilesKey] = AiPreferencesKeysAndCodec.encodeProfiles(profiles)
            val currentActiveId = prefs[AiPreferencesKeysAndCodec.aiActiveProfileIdKey]
            if (currentActiveId.isNullOrBlank() || profiles.none { it.id == currentActiveId }) {
                prefs[AiPreferencesKeysAndCodec.aiActiveProfileIdKey] = savedId
            }
            // Keep legacy values synchronized for downgrade compatibility.
            prefs[AiPreferencesKeysAndCodec.aiBaseUrlKey] = updated.baseUrl
            prefs[AiPreferencesKeysAndCodec.aiApiKeyKey] = updated.apiKey
            prefs[AiPreferencesKeysAndCodec.aiModelIdKey] = updated.modelId
        }
        return savedId
    }

    suspend fun saveEndpointConfig(baseUrl: String, apiKey: String, modelId: String) {
        val current = currentConfig()
        saveProviderConfig(current.providerId, current.providerName, baseUrl, apiKey, modelId)
    }
}
