package com.amresalehin.emregallery.gallery.home

import android.app.Application
import android.content.Context
import com.amresalehin.emregallery.core.preferences.EmrePreferencesCoordinator
import com.amresalehin.emregallery.core.preferences.EmrePreferencesStateHolder
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Handles metadata, tag, album, vault PIN, OCR, and search preference mutations.
 */
internal class EmreMetadataActionCoordinator(
    private val application: Application,
    private val appContext: Context,
    private val prefs: PreferencesRepository,
    private val prefsSlices: EmrePreferencesStateHolder,
    private val prefsCoordinator: EmrePreferencesCoordinator,
    private val scope: CoroutineScope,
    private val onRefreshMedia: () -> Unit
) {

    fun setHiddenGalleryFolderVisible(path: String, visible: Boolean) {
        scope.launch { prefs.setHiddenGalleryFolderVisible(path, visible) }
    }

    fun setGalleryFolderVisible(path: String, visible: Boolean) {
        scope.launch { prefs.setGalleryFolderVisible(path, visible) }
    }

    // --- Preference & Metadata Mutations ---
    fun completeWelcome() {
        com.amresalehin.emregallery.LaunchState.persistWelcome(appContext, true)
        scope.launch {
            prefs.setCompletedWelcome(true)
            onRefreshMedia()
        }
    }

    fun setTheme(theme: String) {
        scope.launch { prefs.setTheme(theme) }
    }

    fun deleteCustomAlbum(albumId: String) {
        scope.launch { prefs.deleteCustomAlbum(albumId) }
    }

    fun renameCustomAlbum(albumId: String, newName: String) {
        scope.launch { prefs.renameCustomAlbum(albumId, newName) }
    }

    fun removeMediaBatchFromCustomAlbum(albumId: String, uris: Collection<String>) {
        scope.launch { prefs.removeMediaBatchFromCustomAlbum(albumId, uris) }
    }

    fun toggleFavourite(uri: String) {
        scope.launch { prefs.toggleFavourite(uri) }
    }

    fun setArchived(uri: String, archived: Boolean) {
        scope.launch { prefs.setArchived(uri, archived) }
    }

    fun addTagForMedia(uri: String, tag: String) {
        scope.launch { prefs.addTagForMedia(uri, tag) }
    }

    fun addTagsForMedia(uri: String, tags: Collection<String>) {
        scope.launch { prefs.addTagsForMedia(uri, tags) }
    }

    fun addTagForMediaBatch(uris: Collection<String>, tag: String) {
        scope.launch { prefs.addTagForMediaBatch(uris, tag) }
    }

    fun renameTagPath(oldPath: String, newPath: String, includeAiTags: Boolean = true) {
        scope.launch {
            prefs.renameTagPath(oldPath, newPath)
            if (includeAiTags) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
                            .getInstance(appContext)
                            .renameTagPath(oldPath, newPath)
                    }
                }
            }
        }
    }

    fun deleteTagPath(path: String, includeDescendants: Boolean = true, includeAiTags: Boolean = true) {
        scope.launch {
            prefs.deleteTagPath(path, includeDescendants)
            if (includeAiTags) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
                            .getInstance(appContext)
                            .deleteTagPath(path, includeDescendants)
                    }
                }
            }
        }
    }

    fun addPersonForMedia(uri: String, person: String) {
        scope.launch { prefs.addPersonForMedia(uri, person) }
    }

    fun addRecentSearch(query: String) {
        scope.launch { prefs.addRecentSearch(query) }
    }

    fun clearRecentSearches() {
        scope.launch { prefs.clearRecentSearches() }
    }

    fun setLockedFolderPin(pin: String) {
        scope.launch { prefs.setLockedFolderPin(pin) }
    }

    suspend fun verifyLockedFolderPin(pin: String): Boolean = prefs.verifyLockedFolderPin(pin)

    suspend fun getPinLockoutRemainingMillis(): Long = prefs.getPinLockoutRemainingMillis()

    fun resetPinLockout() {
        scope.launch { prefs.resetPinLockout() }
    }

    fun setOcrModel(model: String) {
        scope.launch { prefs.setOcrModel(model) }
    }

    fun setOcrEngine(engine: String) {
        scope.launch { prefs.setOcrEngine(engine) }
    }

    fun toggleOcrLanguage(code: String) =
        prefsCoordinator.toggleOcrLanguage(prefsSlices.ocr.value.languages, code)

    fun toggleMlKitLanguage(code: String) =
        prefsCoordinator.toggleMlKitLanguage(prefsSlices.ocr.value.mlKitLanguages, code)

    fun togglePpOcrScriptPack(code: String) =
        prefsCoordinator.togglePpOcrScriptPack(prefsSlices.ocr.value.ppOcrScriptPacks, code)

    fun setOcrAutoIndexEnabled(enabled: Boolean) {
        scope.launch {
            prefs.setOcrAutoIndexEnabled(enabled)
            com.amresalehin.emregallery.intelligence.ocr.OcrBackgroundScheduler.syncSchedule(
                context = application,
                enabled = enabled,
                enqueueCatchUp = enabled
            )
        }
    }

    fun setFolderSortOrder(value: String) {
        scope.launch { prefs.setFolderSortOrder(value) }
    }

    fun setSearchSortOrder(value: String) { scope.launch { prefs.setSearchSortOrder(value) } }
    fun setSearchGroupBy(value: String) { scope.launch { prefs.setSearchGroupBy(value) } }
    fun setSearchGridColumns(value: Int) { scope.launch { prefs.setSearchGridColumns(value) } }
    fun setSearchGridStyle(value: String) { scope.launch { prefs.setSearchGridStyle(value) } }
    fun setSearchListView(value: Boolean) { scope.launch { prefs.setSearchListView(value) } }
}
