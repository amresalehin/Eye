package com.amresalehin.emregallery.core.preferences

import android.content.Context
import kotlinx.coroutines.flow.Flow

/**
 * Unified AI preferences facade coordinating provider profiles, per-feature routing,
 * and media-analysis prompt/privacy/request settings.
 */
class AiPreferencesManager(private val context: Context) {

    private val providerStore = AiProviderProfilesStore(context)
    private val analysisStore = AiAnalysisSettingsStore(context)

    val providers: Flow<List<AiProviderProfile>>
        get() = providerStore.providers

    val activeProviderId: Flow<String>
        get() = providerStore.activeProviderId

    val aiConfig: Flow<AiConfig>
        get() = providerStore.aiConfig

    val featureAssignments: Flow<Map<AiFeatureSlot, String>>
        get() = providerStore.featureAssignments

    fun configFor(slot: AiFeatureSlot): Flow<AiConfig> = providerStore.configFor(slot)

    suspend fun currentConfig(): AiConfig = providerStore.currentConfig()

    suspend fun currentConfigFor(slot: AiFeatureSlot): AiConfig = providerStore.currentConfigFor(slot)

    suspend fun setFeatureProvider(slot: AiFeatureSlot, providerId: String?) =
        providerStore.setFeatureProvider(slot, providerId)

    suspend fun addProvider(name: String): String = providerStore.addProvider(name)

    suspend fun selectProvider(id: String) = providerStore.selectProvider(id)

    suspend fun renameProvider(id: String, name: String) = providerStore.renameProvider(id, name)

    suspend fun deleteProvider(id: String) = providerStore.deleteProvider(id)

    suspend fun setEnabled(enabled: Boolean) = analysisStore.setEnabled(enabled)

    suspend fun setBaseUrl(baseUrl: String) = providerStore.setBaseUrl(baseUrl)

    suspend fun setApiKey(apiKey: String) = providerStore.setApiKey(apiKey)

    suspend fun setModelId(modelId: String) = providerStore.setModelId(modelId)

    suspend fun saveProviderConfig(
        providerId: String,
        name: String,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        protocolOverride: String = "auto",
        customHeadersJson: String = ""
    ): String = providerStore.saveProviderConfig(
        providerId, name, baseUrl, apiKey, modelId, protocolOverride, customHeadersJson
    )

    suspend fun saveEndpointConfig(baseUrl: String, apiKey: String, modelId: String) =
        providerStore.saveEndpointConfig(baseUrl, apiKey, modelId)

    suspend fun setAutoApplyTags(enabled: Boolean) = analysisStore.setAutoApplyTags(enabled)

    suspend fun setAutoOrganizeCollections(enabled: Boolean) = analysisStore.setAutoOrganizeCollections(enabled)

    suspend fun setCustomPromptInstructions(instructions: String) =
        analysisStore.setCustomPromptInstructions(instructions)

    suspend fun setAnalysisPromptTemplate(template: String) =
        analysisStore.setAnalysisPromptTemplate(template)

    suspend fun setAnalysisOutputRequirements(requirements: String) =
        analysisStore.setAnalysisOutputRequirements(requirements)

    suspend fun setAnalysisSystemPrompt(prompt: String) = analysisStore.setAnalysisSystemPrompt(prompt)

    suspend fun setAnalysisFinalPromptOverride(prompt: String) =
        analysisStore.setAnalysisFinalPromptOverride(prompt)

    suspend fun setBatchDelayMs(delayMs: Long) = analysisStore.setBatchDelayMs(delayMs)

    suspend fun setStrictLocalOnly(strict: Boolean) = analysisStore.setStrictLocalOnly(strict)

    suspend fun setMediaAnalysisPrivacy(
        includeMetadataContext: Boolean,
        includeFileName: Boolean,
        includeLocalPath: Boolean,
        includeDateTime: Boolean,
        includeLocation: Boolean,
        includePeople: Boolean
    ) = analysisStore.setMediaAnalysisPrivacy(
        includeMetadataContext, includeFileName, includeLocalPath, includeDateTime, includeLocation, includePeople
    )

    suspend fun setMediaAnalysisRequestParams(
        temperature: Float,
        maxTokens: Int,
        timeoutSec: Int,
        forceJsonMode: Boolean,
        imageMaxDimension: Int,
        imageJpegQuality: Int
    ) = analysisStore.setMediaAnalysisRequestParams(
        temperature, maxTokens, timeoutSec, forceJsonMode, imageMaxDimension, imageJpegQuality
    )
}
