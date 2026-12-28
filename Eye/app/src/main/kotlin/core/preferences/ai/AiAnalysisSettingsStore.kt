package com.amresalehin.emregallery.core.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit

/** Manages AI analysis toggle, prompt templates, privacy flags, and request tuning parameters. */
internal class AiAnalysisSettingsStore(private val context: Context) {
    suspend fun setEnabled(enabled: Boolean) {
        context.galleryDataStore.edit { it[AiPreferencesKeysAndCodec.aiEnabledKey] = enabled }
    }

    suspend fun setAutoApplyTags(enabled: Boolean) {
        context.galleryDataStore.edit { it[AiPreferencesKeysAndCodec.aiAutoApplyTagsKey] = enabled }
    }

    suspend fun setAutoOrganizeCollections(enabled: Boolean) {
        context.galleryDataStore.edit { it[AiPreferencesKeysAndCodec.aiAutoOrganizeCollectionsKey] = enabled }
    }

    suspend fun setCustomPromptInstructions(instructions: String) {
        context.galleryDataStore.edit { it[AiPreferencesKeysAndCodec.aiCustomPromptKey] = instructions.trim() }
    }

    suspend fun setAnalysisPromptTemplate(template: String) {
        context.galleryDataStore.edit { it[AiPreferencesKeysAndCodec.aiAnalysisPromptTemplateKey] = template }
    }

    suspend fun setAnalysisOutputRequirements(requirements: String) {
        context.galleryDataStore.edit { it[AiPreferencesKeysAndCodec.aiAnalysisOutputRequirementsKey] = requirements }
    }

    suspend fun setAnalysisSystemPrompt(prompt: String) {
        val trimmed = prompt.trim()
        context.galleryDataStore.edit { prefs ->
            if (trimmed.isEmpty()) prefs.remove(AiPreferencesKeysAndCodec.aiAnalysisSystemPromptKey)
            else prefs[AiPreferencesKeysAndCodec.aiAnalysisSystemPromptKey] = trimmed
        }
    }

    suspend fun setAnalysisFinalPromptOverride(prompt: String) {
        val trimmed = prompt.trim()
        context.galleryDataStore.edit { prefs ->
            if (trimmed.isEmpty()) prefs.remove(AiPreferencesKeysAndCodec.aiAnalysisFinalPromptOverrideKey)
            else prefs[AiPreferencesKeysAndCodec.aiAnalysisFinalPromptOverrideKey] = trimmed
        }
    }

    suspend fun setBatchDelayMs(delayMs: Long) {
        context.galleryDataStore.edit { it[AiPreferencesKeysAndCodec.aiBatchDelayMsKey] = delayMs.coerceAtLeast(0L) }
    }

    suspend fun setStrictLocalOnly(strict: Boolean) {
        context.galleryDataStore.edit { it[AiPreferencesKeysAndCodec.aiStrictLocalOnlyKey] = strict }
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
            prefs[AiPreferencesKeysAndCodec.aiIncludeMetadataContextKey] = includeMetadataContext
            prefs[AiPreferencesKeysAndCodec.aiIncludeFileNameKey] = includeFileName
            prefs[AiPreferencesKeysAndCodec.aiIncludeLocalPathKey] = includeLocalPath
            prefs[AiPreferencesKeysAndCodec.aiIncludeDateTimeKey] = includeDateTime
            prefs[AiPreferencesKeysAndCodec.aiIncludeLocationKey] = includeLocation
            prefs[AiPreferencesKeysAndCodec.aiIncludePeopleKey] = includePeople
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
            prefs[AiPreferencesKeysAndCodec.aiAnalysisTemperatureKey] = temperature.coerceIn(0f, 2f)
            prefs[AiPreferencesKeysAndCodec.aiAnalysisMaxTokensKey] = maxTokens.coerceIn(128, 65536)
            prefs[AiPreferencesKeysAndCodec.aiAnalysisTimeoutSecKey] = timeoutSec.coerceIn(15, 600)
            prefs[AiPreferencesKeysAndCodec.aiAnalysisForceJsonModeKey] = forceJsonMode
            prefs[AiPreferencesKeysAndCodec.aiAnalysisImageMaxDimKey] = imageMaxDimension.coerceIn(384, 4096)
            prefs[AiPreferencesKeysAndCodec.aiAnalysisImageJpegQualityKey] = imageJpegQuality.coerceIn(40, 100)
        }
    }
}
