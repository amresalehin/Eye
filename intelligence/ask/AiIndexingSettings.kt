package com.amresalehin.emregallery.intelligence.ask

import android.content.Context

/**
 * Persists a folder scope for AI Vision indexing independently from Face Recognition.
 */
object AiIndexingSettings {
    private const val PREFS_NAME = "ai_indexing_settings"
    private const val KEY_INDEX_ALL_FOLDERS = "index_all_folders"
    private const val KEY_SELECTED_FOLDERS = "selected_folders"
    private const val KEY_EXCLUDED_FOLDERS = "excluded_folders"

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isIndexAllFolders(context: Context): Boolean =
        preferences(context).getBoolean(KEY_INDEX_ALL_FOLDERS, true)

    fun setIndexAllFolders(context: Context, all: Boolean) {
        preferences(context).edit().putBoolean(KEY_INDEX_ALL_FOLDERS, all).apply()
    }

    fun getSelectedFolders(context: Context): Set<String> {
        val selected = preferences(context).getStringSet(KEY_SELECTED_FOLDERS, null)
        return selected?.mapTo(HashSet()) { normalizeFolderPath(it) } ?: emptySet()
    }

    fun setSelectedFolders(context: Context, folders: Set<String>) {
        val normalized = folders.mapTo(HashSet()) { normalizeFolderPath(it) }
        preferences(context).edit().putStringSet(KEY_SELECTED_FOLDERS, normalized).apply()
    }

    fun getExcludedFolders(context: Context): Set<String> {
        val excluded = preferences(context).getStringSet(KEY_EXCLUDED_FOLDERS, null)
        return excluded?.mapTo(HashSet()) { normalizeFolderPath(it) } ?: emptySet()
    }

    fun setExcludedFolders(context: Context, folders: Set<String>) {
        val normalized = folders.mapTo(HashSet()) { normalizeFolderPath(it) }
        preferences(context).edit().putStringSet(KEY_EXCLUDED_FOLDERS, normalized).apply()
    }

    fun isFolderExcluded(context: Context, relativePath: String): Boolean {
        val normalized = normalizeFolderPath(relativePath)
        return normalized in getExcludedFolders(context)
    }

    fun normalizeFolderPath(relativePath: String): String =
        relativePath.trim().replace('\\', '/').trim('/').ifBlank { "Internal storage" }

    fun <T> filterMediaForAiIndexing(
        context: Context,
        media: List<T>,
        pathSelector: (T) -> String
    ): List<T> {
        return filterMediaByFolders(
            media = media,
            allFolders = isIndexAllFolders(context),
            selectedFolders = getSelectedFolders(context),
            excludedFolders = getExcludedFolders(context),
            pathSelector = pathSelector
        )
    }

    internal fun <T> filterMediaByFolders(
        media: List<T>,
        allFolders: Boolean,
        selectedFolders: Set<String>,
        excludedFolders: Set<String> = emptySet(),
        pathSelector: (T) -> String
    ): List<T> {
        val normalizedSelected = selectedFolders.mapTo(HashSet()) { normalizeFolderPath(it) }
        val normalizedExcluded = excludedFolders.mapTo(HashSet()) { normalizeFolderPath(it) }
        val base = if (allFolders || normalizedSelected.isEmpty()) {
            media
        } else {
            media.filter { item -> normalizeFolderPath(pathSelector(item)) in normalizedSelected }
        }
        if (normalizedExcluded.isEmpty()) return base
        return base.filterNot { item -> normalizeFolderPath(pathSelector(item)) in normalizedExcluded }
    }
}
