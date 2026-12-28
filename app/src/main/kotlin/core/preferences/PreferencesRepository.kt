package com.amresalehin.emregallery.core.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

val Context.galleryDataStore: DataStore<Preferences> by preferencesDataStore(name = "emre_gallery")

/**
 * Unified facade providing access to domain-specific preference contracts via Kotlin interface delegation:
 * - [uiPrefs]: UI, theme, sorting, grouping, and onboarding preferences
 * - [vaultPrefs]: Security, locked folder PIN hash, and biometrics
 * - [ocrPrefs]: OCR models, languages, and engines
 * - [mediaPrefs]: Albums, tags, people, favorites, trash bin, archive, and search history
 * - [downloaderPrefs]: Media downloader quality, filters, and browser search settings
 * - [aiPrefs]: Custom API key AI configuration & smart organization
 */
class PreferencesRepository private constructor(
    val uiPrefs: UiPreferencesManager,
    val vaultPrefs: VaultPreferencesManager,
    val ocrPrefs: OcrPreferencesManager,
    val mediaPrefs: MediaCollectionsPreferencesManager,
    val downloaderPrefs: DownloaderPreferencesManager,
    val aiPrefs: AiPreferencesManager
) : UiPreferencesContract by UiPreferencesAdapter(uiPrefs),
    VaultPreferencesContract by VaultPreferencesAdapter(vaultPrefs),
    OcrPreferencesContract by OcrPreferencesAdapter(ocrPrefs),
    MediaCollectionsPreferencesContract by MediaCollectionsPreferencesAdapter(mediaPrefs),
    DownloaderPreferencesContract by DownloaderPreferencesAdapter(downloaderPrefs),
    AiPreferencesContract by AiPreferencesAdapter(aiPrefs) {

    constructor(context: Context) : this(
        uiPrefs = UiPreferencesManager(context),
        vaultPrefs = VaultPreferencesManager(context),
        ocrPrefs = OcrPreferencesManager(context),
        mediaPrefs = MediaCollectionsPreferencesManager(context),
        downloaderPrefs = DownloaderPreferencesManager(context),
        aiPrefs = AiPreferencesManager(context)
    )

    companion object {
        @Volatile
        private var sharedInstance: PreferencesRepository? = null
        @Volatile
        private var sharedAppContext: Context? = null

        fun getInstance(context: Context): PreferencesRepository {
            val appCtx = context.applicationContext
            val existing = sharedInstance
            if (existing != null && sharedAppContext === appCtx) return existing
            return synchronized(this) {
                val current = sharedInstance
                if (current != null && sharedAppContext === appCtx) {
                    current
                } else {
                    PreferencesRepository(appCtx).also {
                        sharedInstance = it
                        sharedAppContext = appCtx
                    }
                }
            }
        }
    }
}
