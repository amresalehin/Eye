package com.amresalehin.emregallery.ai

import android.content.Context

/**
 * Persists a folder scope and sensitive-folder cloud exclusions for AI Vision indexing
 * independently from Face Recognition.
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
        return selected?.let { HashSet(it) } ?: emptySet()
    }

    fun setSelectedFolders(context: Context, folders: Set<String>) {
        preferences(context).edit().putStringSet(KEY_SELECTED_FOLDERS, HashSet(folders)).apply()
    }

    fun getExcludedFolders(context: Context): Set<String> {
        val excluded = preferences(context).getStringSet(KEY_EXCLUDED_FOLDERS, null)
        return excluded
            ?.map { normalizeFolderPath(it) }
            ?.filter { it.isNotBlank() }
            ?.toSet()
            ?: emptySet()
    }

    fun setExcludedFolders(context: Context, folders: Set<String>) {
        val normalized = folders
            .map { it.trim().trim('/') }
            .filter { it.isNotBlank() }
            .map { normalizeFolderPath(it) }
            .toCollection(HashSet())
        preferences(context).edit().putStringSet(KEY_EXCLUDED_FOLDERS, normalized).apply()
    }

    fun addExcludedFolder(context: Context, relativePath: String) {
        val trimmed = relativePath.trim().trim('/')
        if (trimmed.isBlank()) return
        val updated = getExcludedFolders(context).toMutableSet()
        updated.add(normalizeFolderPath(trimmed))
        setExcludedFolders(context, updated)
    }

    fun removeExcludedFolder(context: Context, relativePath: String) {
        val target = normalizeFolderPath(relativePath)
        val updated = getExcludedFolders(context)
            .filterNot { it.equals(target, ignoreCase = true) }
            .toSet()
        setExcludedFolders(context, updated)
    }

    fun isFolderExcluded(context: Context, relativePath: String): Boolean =
        isFolderExcluded(relativePath, getExcludedFolders(context))

    internal fun isFolderExcluded(relativePath: String, excludedFolders: Set<String>): Boolean {
        if (excludedFolders.isEmpty()) return false
        val normalizedPath = normalizeFolderPath(relativePath)
        return excludedFolders.any { rawExcluded ->
            val excluded = normalizeFolderPath(rawExcluded)
            normalizedPath.equals(excluded, ignoreCase = true) ||
                normalizedPath.startsWith("$excluded/", ignoreCase = true) ||
                normalizedPath.endsWith("/$excluded", ignoreCase = true)
        }
    }

    fun normalizeFolderPath(relativePath: String): String =
        relativePath.trim().trim('/').ifBlank { "Internal storage" }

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
        val allowedBySelection = if (allFolders || selectedFolders.isEmpty()) {
            media
        } else {
            media.filter { item ->
                normalizeFolderPath(pathSelector(item)) in selectedFolders
            }
        }
        if (excludedFolders.isEmpty()) return allowedBySelection
        return allowedBySelection.filterNot { item ->
            isFolderExcluded(pathSelector(item), excludedFolders)
        }
    }
}
