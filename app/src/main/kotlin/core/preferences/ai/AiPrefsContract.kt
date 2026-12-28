package com.amresalehin.emregallery.core.preferences

import kotlinx.coroutines.flow.Flow

/** Unified custom API AI provider profiles, prompts, privacy, and request parameters contract. */
interface AiPreferencesContract {
    val aiConfig: Flow<AiConfig>
    val aiProviders: Flow<List<AiProviderProfile>>
    val aiFeatureAssignments: Flow<Map<AiFeatureSlot, String>>
    fun aiConfigFor(slot: AiFeatureSlot) : Flow<AiConfig>
    suspend fun setAiFeatureProvider(slot: AiFeatureSlot, providerId: String?)
    val activeAiProviderId: Flow<String>
    suspend fun addAiProvider(name: String) : String
    suspend fun selectAiProvider(id: String)
    suspend fun renameAiProvider(id: String, name: String)
    suspend fun deleteAiProvider(id: String)
    suspend fun setAiEnabled(enabled: Boolean)
    suspend fun setAiBaseUrl(baseUrl: String)
    suspend fun setAiApiKey(apiKey: String)
    suspend fun setAiModelId(modelId: String)
    suspend fun saveAiEndpointConfig(baseUrl: String, apiKey: String, modelId: String)
    suspend fun saveAiProviderConfig(
        providerId: String,
        name: String,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        protocolOverride: String = "auto",
        customHeadersJson: String = ""
    ) : String
    suspend fun setAiAutoApplyTags(enabled: Boolean)
    suspend fun setAiAutoOrganizeCollections(enabled: Boolean)
    suspend fun setAiCustomPromptInstructions(instructions: String)
    suspend fun setAiAnalysisPromptTemplate(template: String)
    suspend fun setAnalysisOutputRequirements(requirements: String)
    suspend fun setAiAnalysisOutputRequirements(requirements: String)
    suspend fun setAiAnalysisSystemPrompt(prompt: String)
    suspend fun setAiAnalysisFinalPromptOverride(prompt: String)
    suspend fun setAiStrictLocalOnly(strict: Boolean)
    suspend fun setAiBatchDelayMs(delayMs: Long)
    suspend fun setAiMediaAnalysisPrivacy(
        includeMetadataContext: Boolean,
        includeFileName: Boolean,
        includeLocalPath: Boolean,
        includeDateTime: Boolean,
        includeLocation: Boolean,
        includePeople: Boolean
    )
    suspend fun setAiMediaAnalysisRequestParams(
        temperature: Float,
        maxTokens: Int,
        timeoutSec: Int,
        forceJsonMode: Boolean,
        imageMaxDimension: Int,
        imageJpegQuality: Int
    )
}

internal class AiPreferencesAdapter(
    private val aiPrefs: AiPreferencesManager
) : AiPreferencesContract {
    override val aiConfig: Flow<AiConfig> get() = aiPrefs.aiConfig
    override val aiProviders: Flow<List<AiProviderProfile>> get() = aiPrefs.providers
    override val aiFeatureAssignments: Flow<Map<AiFeatureSlot, String>> get() = aiPrefs.featureAssignments
    override fun aiConfigFor(slot: AiFeatureSlot) : Flow<AiConfig> = aiPrefs.configFor(slot)
    override suspend fun setAiFeatureProvider(slot: AiFeatureSlot, providerId: String?) = aiPrefs.setFeatureProvider(slot, providerId)
    override val activeAiProviderId: Flow<String> get() = aiPrefs.activeProviderId
    override suspend fun addAiProvider(name: String) : String = aiPrefs.addProvider(name)
    override suspend fun selectAiProvider(id: String) = aiPrefs.selectProvider(id)
    override suspend fun renameAiProvider(id: String, name: String) = aiPrefs.renameProvider(id, name)
    override suspend fun deleteAiProvider(id: String) = aiPrefs.deleteProvider(id)
    override suspend fun setAiEnabled(enabled: Boolean) = aiPrefs.setEnabled(enabled)
    override suspend fun setAiBaseUrl(baseUrl: String) = aiPrefs.setBaseUrl(baseUrl)
    override suspend fun setAiApiKey(apiKey: String) = aiPrefs.setApiKey(apiKey)
    override suspend fun setAiModelId(modelId: String) = aiPrefs.setModelId(modelId)
    override suspend fun saveAiEndpointConfig(baseUrl: String, apiKey: String, modelId: String) = aiPrefs.saveEndpointConfig(baseUrl, apiKey, modelId)
    override suspend fun saveAiProviderConfig(
        providerId: String,
        name: String,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        protocolOverride: String,
        customHeadersJson: String) : String = aiPrefs.saveProviderConfig(
        providerId = providerId,
        name = name,
        baseUrl = baseUrl,
        apiKey = apiKey,
        modelId = modelId,
        protocolOverride = protocolOverride,
        customHeadersJson = customHeadersJson
    )
    override suspend fun setAiAutoApplyTags(enabled: Boolean) = aiPrefs.setAutoApplyTags(enabled)
    override suspend fun setAiAutoOrganizeCollections(enabled: Boolean) = aiPrefs.setAutoOrganizeCollections(enabled)
    override suspend fun setAiCustomPromptInstructions(instructions: String) = aiPrefs.setCustomPromptInstructions(instructions)
    override suspend fun setAiAnalysisPromptTemplate(template: String) = aiPrefs.setAnalysisPromptTemplate(template)
    override suspend fun setAnalysisOutputRequirements(requirements: String) = aiPrefs.setAnalysisOutputRequirements(requirements)
    override suspend fun setAiAnalysisOutputRequirements(requirements: String) = aiPrefs.setAnalysisOutputRequirements(requirements)
    override suspend fun setAiAnalysisSystemPrompt(prompt: String) = aiPrefs.setAnalysisSystemPrompt(prompt)
    override suspend fun setAiAnalysisFinalPromptOverride(prompt: String) = aiPrefs.setAnalysisFinalPromptOverride(prompt)
    override suspend fun setAiStrictLocalOnly(strict: Boolean) = aiPrefs.setStrictLocalOnly(strict)
    override suspend fun setAiBatchDelayMs(delayMs: Long) = aiPrefs.setBatchDelayMs(delayMs)
    override suspend fun setAiMediaAnalysisPrivacy(
        includeMetadataContext: Boolean,
        includeFileName: Boolean,
        includeLocalPath: Boolean,
        includeDateTime: Boolean,
        includeLocation: Boolean,
        includePeople: Boolean) = aiPrefs.setMediaAnalysisPrivacy(
        includeMetadataContext = includeMetadataContext,
        includeFileName = includeFileName,
        includeLocalPath = includeLocalPath,
        includeDateTime = includeDateTime,
        includeLocation = includeLocation,
        includePeople = includePeople
    )
    override suspend fun setAiMediaAnalysisRequestParams(
        temperature: Float,
        maxTokens: Int,
        timeoutSec: Int,
        forceJsonMode: Boolean,
        imageMaxDimension: Int,
        imageJpegQuality: Int) = aiPrefs.setMediaAnalysisRequestParams(
        temperature = temperature,
        maxTokens = maxTokens,
        timeoutSec = timeoutSec,
        forceJsonMode = forceJsonMode,
        imageMaxDimension = imageMaxDimension,
        imageJpegQuality = imageJpegQuality
    )
}
