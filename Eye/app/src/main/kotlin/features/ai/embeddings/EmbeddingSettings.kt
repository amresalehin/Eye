package com.amresalehin.emregallery.ai.embeddings

import android.content.Context
import com.amresalehin.emregallery.ai.constellation.*

/**
 * Persists folder scope and active model profile for on-device Semantic Search indexing
 * independently from OCR, AI Vision, and Face Recognition.
 */
object SemanticIndexingSettings {
    private const val PREFS_NAME = "semantic_indexing_settings"
    private const val KEY_INDEX_ALL_FOLDERS = "index_all_folders"
    private const val KEY_SELECTED_FOLDERS = "selected_folders"
    private const val KEY_MODEL_PROFILE = "model_profile"

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSelectedProfile(context: Context): SemanticModelProfile {
        val saved = preferences(context).getString(KEY_MODEL_PROFILE, null)
        SemanticModelProfile.fromId(saved)?.let { return it }
        // Preserve existing Fast installs without forcing a re-download; default fresh installs to Accurate Multilingual.
        return if (SemanticModelManager.isInstalled(context, SemanticModelProfile.FAST)) {
            SemanticModelProfile.FAST
        } else {
            SemanticModelProfile.ACCURATE_MULTILINGUAL
        }
    }

    fun setSelectedProfile(context: Context, profile: SemanticModelProfile) {
        preferences(context).edit().putString(KEY_MODEL_PROFILE, profile.id).apply()
    }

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
        val normalized = folders.mapTo(HashSet()) { normalizeFolderPath(it) }
        preferences(context).edit().putStringSet(KEY_SELECTED_FOLDERS, normalized).apply()
    }

    fun normalizeFolderPath(relativePath: String): String =
        relativePath.replace('\\', '/').trim().trim('/').ifBlank { "Internal storage" }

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
