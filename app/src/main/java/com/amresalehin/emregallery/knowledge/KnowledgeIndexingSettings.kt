package com.amresalehin.emregallery.knowledge

import android.content.Context
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import kotlinx.coroutines.flow.first

/**
 * Persists folder scope and AI engine/provider selection for Knowledge Extraction
 * independently from OCR, AI Vision, Semantic Search, and Face Recognition.
 */
object KnowledgeIndexingSettings {
    private const val PREFS_NAME = "knowledge_indexing_settings"
    private const val KEY_INDEX_ALL_FOLDERS = "index_all_folders"
    private const val KEY_SELECTED_FOLDERS = "selected_folders"
    private const val KEY_SELECTED_PROVIDER_ID = "selected_provider_id"

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isIndexAllFolders(context: Context): Boolean =
        preferences(context).getBoolean(KEY_INDEX_ALL_FOLDERS, true)

    fun setIndexAllFolders(context: Context, all: Boolean) {
        preferences(context).edit().putBoolean(KEY_INDEX_ALL_FOLDERS, all).apply()
    }

    fun getSelectedFolders(context: Context): Set<String> {
        val selected = preferences(context).getStringSet(KEY_SELECTED_FOLDERS, null)
        return selected?.let { HashSet(it) } ?: emptySet()
    }

    fun setSelectedFolders(context: Context, folders: Set<String>) {
        preferences(context).edit().putStringSet(KEY_SELECTED_FOLDERS, HashSet(folders)).apply()
    }

    fun getSelectedProviderId(context: Context): String? =
        preferences(context).getString(KEY_SELECTED_PROVIDER_ID, null)?.takeIf { it.isNotBlank() }

    fun setSelectedProviderId(context: Context, providerId: String) {
        preferences(context).edit().putString(KEY_SELECTED_PROVIDER_ID, providerId.trim()).apply()
    }

    /**
     * Resolves the active [AiConfig] for Knowledge Extraction.
     * Uses the user's dedicated Knowledge provider selection if it is still configured,
     * falling back to the globally active AI provider.
     */
    suspend fun resolveKnowledgeAiConfig(context: Context): AiConfig {
        val aiPrefs = AiPreferencesManager(context.applicationContext)
        val baseConfig = runCatching { aiPrefs.currentConfig() }.getOrDefault(AiConfig())
        val selectedId = getSelectedProviderId(context) ?: return baseConfig
        val profiles = runCatching { aiPrefs.providers.first() }.getOrDefault(emptyList())
        val chosen = profiles.firstOrNull { it.id == selectedId && it.isConfigured } ?: return baseConfig
        return baseConfig.copy(
            baseUrl = chosen.baseUrl.trim().trimEnd('/'),
            apiKey = chosen.apiKey.trim(),
            modelId = chosen.modelId.trim(),
            providerId = chosen.id,
            providerName = chosen.name
        )
    }

    fun normalizeFolderPath(relativePath: String): String =
        relativePath.trim().trim('/').ifBlank { "Internal storage" }

    fun <T> filterMediaForKnowledgeIndexing(
        context: Context,
        media: List<T>,
        pathSelector: (T) -> String
    ): List<T> = filterMediaByFolders(
        media = media,
        allFolders = isIndexAllFolders(context),
        selectedFolders = getSelectedFolders(context),
        pathSelector = pathSelector
    )

    internal fun <T> filterMediaByFolders(
        media: List<T>,
        allFolders: Boolean,
        selectedFolders: Set<String>,
        pathSelector: (T) -> String
    ): List<T> {
        if (allFolders) return media
        if (selectedFolders.isEmpty()) return emptyList()
        val normalizedSelected = selectedFolders.map { normalizeFolderPath(it) }.distinct()
        return media.filter { item ->
            val itemPath = normalizeFolderPath(pathSelector(item))
            normalizedSelected.any { selected ->
                itemPath.equals(selected, ignoreCase = true) ||
                    itemPath.startsWith("$selected/", ignoreCase = true)
            }
        }
    }
}
