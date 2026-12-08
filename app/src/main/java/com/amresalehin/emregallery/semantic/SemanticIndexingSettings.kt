package com.amresalehin.emregallery.semantic

import android.content.Context

/**
 * Persists a folder scope for on-device Semantic Search indexing independently from OCR,
 * AI Vision, and Face Recognition.
 */
object SemanticIndexingSettings {
    private const val PREFS_NAME = "semantic_indexing_settings"
    private const val KEY_INDEX_ALL_FOLDERS = "index_all_folders"
    private const val KEY_SELECTED_FOLDERS = "selected_folders"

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

    fun normalizeFolderPath(relativePath: String): String =
        relativePath.trim().trim('/').ifBlank { "Internal storage" }

    fun <T> filterMediaForSemanticIndexing(
        context: Context,
        media: List<T>,
        pathSelector: (T) -> String
    ): List<T> {
        val all = isIndexAllFolders(context)
        val selected = getSelectedFolders(context)
        if (all || selected.isEmpty()) return media
        return media.filter { item ->
            normalizeFolderPath(pathSelector(item)) in selected
        }
    }
}
