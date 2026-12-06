package com.amresalehin.emregallery.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.amresalehin.emregallery.data.galleryDataStore
import com.amresalehin.emregallery.ocr.PpOcrV5Engine
import com.amresalehin.emregallery.ocr.PpOcrV5ScriptPack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Manages OCR language selections, OCR engine toggles, and model IDs.
 */
class OcrPreferencesManager(private val context: Context) {

    private val ocrLanguagesKey = stringSetPreferencesKey("ocr_languages")
    private val mlKitLanguagesKey = stringSetPreferencesKey("mlkit_languages")
    private val ppOcrScriptPacksKey = stringSetPreferencesKey("ppocr_script_packs")
    private val ocrModelKey = stringPreferencesKey("ocr_model")
    private val ocrEngineKey = stringPreferencesKey("ocr_engine")
    private val ocrAutoIndexEnabledKey = booleanPreferencesKey("ocr_auto_index_enabled")
    private val ocrAutoEscalateLowConfidenceKey = booleanPreferencesKey("ocr_auto_escalate_low_confidence")

    val ocrLanguages: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[ocrLanguagesKey] ?: setOf("eng")
    }.distinctUntilChanged()

    val mlKitLanguages: Flow<Set<String>> = context.galleryDataStore.data.map {
        it[mlKitLanguagesKey] ?: setOf("latin")
    }.distinctUntilChanged()

    val ppOcrScriptPacks: Flow<Set<String>> = context.galleryDataStore.data.map {
        PpOcrV5ScriptPack.normalizeSelection(
            it[ppOcrScriptPacksKey] ?: PpOcrV5ScriptPack.DEFAULT_SELECTION
        )
    }.distinctUntilChanged()

    val ocrModel: Flow<String> = context.galleryDataStore.data.map {
        it[ocrModelKey] ?: "fast"
    }.distinctUntilChanged()

    val ocrEngine: Flow<String> = context.galleryDataStore.data.map {
        it[ocrEngineKey] ?: PpOcrV5Engine.ENGINE_ID
    }.distinctUntilChanged()

    val ocrAutoIndexEnabled: Flow<Boolean> = context.galleryDataStore.data.map {
        it[ocrAutoIndexEnabledKey] ?: false
    }.distinctUntilChanged()

    val ocrAutoEscalateLowConfidence: Flow<Boolean> = context.galleryDataStore.data.map {
        it[ocrAutoEscalateLowConfidenceKey] ?: false
    }.distinctUntilChanged()

    suspend fun setOcrLanguages(languages: Set<String>) {
        context.galleryDataStore.edit { it[ocrLanguagesKey] = languages }
    }

    suspend fun setMlKitLanguages(languages: Set<String>) {
        context.galleryDataStore.edit { it[mlKitLanguagesKey] = languages }
    }

    suspend fun setPpOcrScriptPacks(packs: Set<String>) {
        context.galleryDataStore.edit { it[ppOcrScriptPacksKey] = packs }
    }

    suspend fun setOcrModel(modelId: String) {
        context.galleryDataStore.edit { it[ocrModelKey] = modelId }
    }

    suspend fun setOcrEngine(engine: String) {
        context.galleryDataStore.edit { it[ocrEngineKey] = engine }
    }

    suspend fun setOcrAutoIndexEnabled(enabled: Boolean) {
        context.galleryDataStore.edit { it[ocrAutoIndexEnabledKey] = enabled }
    }

    suspend fun setOcrAutoEscalateLowConfidence(enabled: Boolean) {
        context.galleryDataStore.edit { it[ocrAutoEscalateLowConfidenceKey] = enabled }
    }
}
