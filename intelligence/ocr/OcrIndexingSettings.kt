package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context

/**
 * Persists a folder scope and video-inclusion toggle for OCR indexing
 * independently from AI Vision and Face Recognition.
 */
object OcrIndexingSettings {
    private const val PREFS_NAME = "ocr_indexing_settings"
    private const val KEY_INDEX_ALL_FOLDERS = "index_all_folders"
    private const val KEY_SELECTED_FOLDERS = "selected_folders"
    private const val KEY_VIDEO_OCR_ENABLED = "video_ocr_enabled"

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isVideoOcrEnabled(context: Context): Boolean =
        preferences(context).getBoolean(KEY_VIDEO_OCR_ENABLED, true)

    fun setVideoOcrEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_VIDEO_OCR_ENABLED, enabled).apply()
        OcrSyncEvents.notifyFolderScopeChanged()
    }

    fun isIndexAllFolders(context: Context): Boolean =
        preferences(context).getBoolean(KEY_INDEX_ALL_FOLDERS, true)

    fun setIndexAllFolders(context: Context, all: Boolean) {
        preferences(context).edit().putBoolean(KEY_INDEX_ALL_FOLDERS, all).apply()
        OcrSyncEvents.notifyFolderScopeChanged()
    }

    fun getSelectedFolders(context: Context): Set<String> {
        val selected = preferences(context).getStringSet(KEY_SELECTED_FOLDERS, null)
        return selected?.let { HashSet(it) } ?: emptySet()
    }

    fun setSelectedFolders(context: Context, folders: Set<String>) {
        val normalized = folders.mapTo(HashSet()) { normalizeFolderPath(it) }
        preferences(context).edit().putStringSet(KEY_SELECTED_FOLDERS, normalized).apply()
        OcrSyncEvents.notifyFolderScopeChanged()
    }

    fun normalizeFolderPath(relativePath: String): String =
        relativePath.replace('\\', '/').trim().trim('/').ifBlank { "Internal storage" }

    fun <T> filterMediaForOcrIndexing(
        context: Context,
        media: List<T>,
        pathSelector: (T) -> String
    ): List<T> {
        return filterMediaByFolders(
            media = media,
            allFolders = isIndexAllFolders(context),
            selectedFolders = getSelectedFolders(context),
            pathSelector = pathSelector
        )
    }

    internal fun <T> filterMediaByFolders(
        media: List<T>,
        allFolders: Boolean,
        selectedFolders: Set<String>,
        pathSelector: (T) -> String
    ): List<T> {
        if (allFolders || selectedFolders.isEmpty()) return media
        return media.filter { item ->
            normalizeFolderPath(pathSelector(item)) in selectedFolders
        }
    }
}
