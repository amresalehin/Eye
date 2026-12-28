package com.amresalehin.emregallery.people.data

import android.content.Context
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngine
import com.amresalehin.emregallery.people.engine.BuffaloLFaceEngineFactory
import com.amresalehin.emregallery.people.engine.FaceEngineRegistry
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.YoloFaceModelManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Dual-engine preferences for on-device face recognition (YOLO v5 & Buffalo L).
 */
data class FaceModelInstallStatus(
    val isYoloInstalled: Boolean = false,
    val isBuffaloLInstalled: Boolean = false
) {
    fun isInstalled(engineId: String): Boolean = when (engineId) {
        BuffaloLFaceEngine.ENGINE_ID -> isBuffaloLInstalled
        YoloFaceConstants.ENGINE_ID -> isYoloInstalled
        else -> false
    }
}

object FaceRecognitionSettings {
    private const val PREFS_NAME = "face_recognition_settings"
    private const val KEY_ACTIVE_ENGINE = "active_face_engine"
    private const val KEY_ENABLED = "face_recognition_enabled"
    private const val KEY_VIDEO_ENABLED = "video_face_recognition_enabled_v2"
    private const val KEY_PET_ENABLED = "pet_recognition_enabled_v2"
    private const val KEY_INDEX_ALL_FOLDERS = "index_all_folders"
    private const val KEY_SELECTED_FOLDERS = "selected_folders"
    private const val KEY_THRESHOLD_MIGRATED_V2 = "face_threshold_migrated_v2"

    const val LOW_DETECTION_CONFIDENCE_THRESHOLD = 0.35f
    const val COMPARISON_IOU_THRESHOLD = 0.50f

    private val _activeEngine = MutableStateFlow(YoloFaceConstants.ENGINE_ID)
    @Volatile private var activeEngineLoaded = false

    private val _enabledNonNull = MutableStateFlow(true)
    @Volatile private var enabledLoaded = false

    private val _videoEnabled = MutableStateFlow(true)
    @Volatile private var videoEnabledLoaded = false

    private val _petEnabled = MutableStateFlow(true)
    @Volatile private var petEnabledLoaded = false

    private val _faceModelStatus = MutableStateFlow(FaceModelInstallStatus())
    @Volatile private var faceModelStatusLoaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun normalizeEngineId(raw: String?): String = when (raw) {
        BuffaloLFaceEngine.ENGINE_ID -> BuffaloLFaceEngine.ENGINE_ID
        else -> YoloFaceConstants.ENGINE_ID
    }

    private fun ensureActiveEngineLoaded(context: Context) {
        if (!activeEngineLoaded) {
            val appCtx = context.applicationContext ?: context
            val savedRaw = prefs(appCtx).getString(KEY_ACTIVE_ENGINE, null)
            val saved = if (savedRaw != null) {
                normalizeEngineId(savedRaw)
            } else {
                val yoloInstalled = runCatching { YoloFaceModelManager.isInstalled(appCtx) }.getOrDefault(false)
                val buffaloInstalled = runCatching { BuffaloLFaceEngine.isModelInstalled(appCtx) }.getOrDefault(false)
                when {
                    buffaloInstalled -> BuffaloLFaceEngine.ENGINE_ID
                    yoloInstalled -> YoloFaceConstants.ENGINE_ID
                    else -> BuffaloLFaceEngine.ENGINE_ID
                }
            }
            _activeEngine.value = saved
            FaceEngineRegistry.activeId = saved
            activeEngineLoaded = true
        }
    }

    fun refreshModelStatus(context: Context): FaceModelInstallStatus {
        val appCtx = context.applicationContext ?: context
        val yoloInstalled = runCatching { YoloFaceModelManager.isInstalled(appCtx) }.getOrDefault(false)
        val buffaloInstalled = runCatching { BuffaloLFaceEngineFactory.isInstalled(appCtx) }.getOrDefault(false)
        val status = FaceModelInstallStatus(
            isYoloInstalled = yoloInstalled,
            isBuffaloLInstalled = buffaloInstalled
        )
        _faceModelStatus.value = status
        faceModelStatusLoaded = true
        return status
    }

    fun faceModelStatusFlow(context: Context): StateFlow<FaceModelInstallStatus> {
        if (!faceModelStatusLoaded) {
            refreshModelStatus(context)
        }
        return _faceModelStatus.asStateFlow()
    }

    fun activeEngineFlow(context: Context): StateFlow<String> {
        ensureActiveEngineLoaded(context)
        return _activeEngine.asStateFlow()
    }

    fun getActiveEngine(context: Context): String {
        ensureActiveEngineLoaded(context)
        return _activeEngine.value
    }

    fun setActiveEngine(context: Context, engineId: String): Boolean {
        val normalized = normalizeEngineId(engineId)
        val changed = !activeEngineLoaded || _activeEngine.value != normalized
        prefs(context).edit().putString(KEY_ACTIVE_ENGINE, normalized).apply()
        _activeEngine.value = normalized
        FaceEngineRegistry.activeId = normalized
        activeEngineLoaded = true
        if (changed) {
            FaceStoreEvents.notifyAllUpdated()
        }
        return true
    }

    fun faceRecognitionEnabledFlow(context: Context): StateFlow<Boolean> {
        if (!enabledLoaded) {
            _enabledNonNull.value = prefs(context).getBoolean(KEY_ENABLED, true)
            enabledLoaded = true
        }
        return _enabledNonNull.asStateFlow()
    }

    fun isFaceRecognitionEnabled(context: Context): Boolean {
        if (!enabledLoaded) {
            _enabledNonNull.value = prefs(context).getBoolean(KEY_ENABLED, true)
            enabledLoaded = true
        }
        return _enabledNonNull.value
    }

    fun setFaceRecognitionEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabledNonNull.value = enabled
        enabledLoaded = true
    }

    fun disableFaceRecognition(context: Context) = setFaceRecognitionEnabled(context, false)

    fun videoRecognitionEnabledFlow(context: Context): StateFlow<Boolean> {
        if (!videoEnabledLoaded) {
            _videoEnabled.value = prefs(context).getBoolean(KEY_VIDEO_ENABLED, true)
            videoEnabledLoaded = true
        }
        return _videoEnabled.asStateFlow()
    }

    fun isVideoRecognitionEnabled(context: Context): Boolean {
        if (!videoEnabledLoaded) {
            _videoEnabled.value = prefs(context).getBoolean(KEY_VIDEO_ENABLED, true)
            videoEnabledLoaded = true
        }
        return _videoEnabled.value
    }

    fun setVideoRecognitionEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VIDEO_ENABLED, enabled).apply()
        _videoEnabled.value = enabled
        videoEnabledLoaded = true
    }

    fun petRecognitionEnabledFlow(context: Context): StateFlow<Boolean> {
        if (!petEnabledLoaded) {
            _petEnabled.value = prefs(context).getBoolean(KEY_PET_ENABLED, true)
            petEnabledLoaded = true
        }
        return _petEnabled.asStateFlow()
    }

    fun isPetRecognitionEnabled(context: Context): Boolean {
        if (!petEnabledLoaded) {
            _petEnabled.value = prefs(context).getBoolean(KEY_PET_ENABLED, true)
            petEnabledLoaded = true
        }
        return _petEnabled.value
    }

    fun setPetRecognitionEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PET_ENABLED, enabled).apply()
        _petEnabled.value = enabled
        petEnabledLoaded = true
    }

    private fun keyPrefix(engineId: String): String =
        if (normalizeEngineId(engineId) == BuffaloLFaceEngine.ENGINE_ID) "buffalo" else "yolo"

    fun defaultDetectionConfidence(engineId: String): Float =
        if (normalizeEngineId(engineId) == BuffaloLFaceEngine.ENGINE_ID) {
            BuffaloLFaceEngine.DEFAULT_DETECTION_CONFIDENCE
        } else {
            YoloFaceConstants.DEFAULT_DETECTION_CONFIDENCE
        }

    fun defaultRecognitionDistance(engineId: String): Float =
        if (normalizeEngineId(engineId) == BuffaloLFaceEngine.ENGINE_ID) {
            BuffaloLFaceEngine.DEFAULT_RECOGNITION_DISTANCE
        } else {
            YoloFaceConstants.DEFAULT_RECOGNITION_DISTANCE
        }

    fun detectionConfidence(context: Context, engineId: String = getActiveEngine(context)): Float {
        val key = "${keyPrefix(engineId)}_detection_confidence"
        return prefs(context).getFloat(key, defaultDetectionConfidence(engineId)).coerceIn(0.30f, 0.90f)
    }

    fun setDetectionConfidence(context: Context, engineId: String = getActiveEngine(context), value: Float) {
        val key = "${keyPrefix(engineId)}_detection_confidence"
        prefs(context).edit().putFloat(key, value.coerceIn(0.30f, 0.90f)).apply()
    }

    private fun maybeMigrateLegacyThresholds(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(KEY_THRESHOLD_MIGRATED_V2, false)) return
        val editor = p.edit()
        if (p.contains("yolo_recognition_distance")) {
            val oldYolo = p.getFloat("yolo_recognition_distance", YoloFaceConstants.DEFAULT_RECOGNITION_DISTANCE)
            if (oldYolo <= 0.30f) {
                editor.putFloat("yolo_recognition_distance", YoloFaceConstants.DEFAULT_RECOGNITION_DISTANCE)
            }
        }
        if (p.contains("buffalo_recognition_distance")) {
            val oldBuffalo = p.getFloat("buffalo_recognition_distance", BuffaloLFaceEngine.DEFAULT_RECOGNITION_DISTANCE)
            if (kotlin.math.abs(oldBuffalo - 0.45f) < 0.01f) {
                editor.putFloat("buffalo_recognition_distance", BuffaloLFaceEngine.DEFAULT_RECOGNITION_DISTANCE)
            }
        }
        editor.putBoolean(KEY_THRESHOLD_MIGRATED_V2, true).apply()
    }

    fun recognitionDistance(context: Context, engineId: String = getActiveEngine(context)): Float {
        maybeMigrateLegacyThresholds(context)
        val key = "${keyPrefix(engineId)}_recognition_distance"
        return prefs(context).getFloat(key, defaultRecognitionDistance(engineId)).coerceIn(0.25f, 0.75f)
    }

    fun setRecognitionDistance(context: Context, engineId: String = getActiveEngine(context), value: Float) {
        val key = "${keyPrefix(engineId)}_recognition_distance"
        val clamped = value.coerceIn(0.25f, 0.75f)
        val prev = prefs(context).getFloat(key, defaultRecognitionDistance(engineId))
        prefs(context).edit()
            .putFloat(key, clamped)
            .putBoolean(KEY_THRESHOLD_MIGRATED_V2, true)
            .apply()
        if (kotlin.math.abs(prev - clamped) > 1e-4f) {
            FaceStoreEvents.notifyPeopleUpdated()
        }
    }

    fun minGroupFaces(context: Context, engineId: String = getActiveEngine(context)): Int {
        val key = "${keyPrefix(engineId)}_min_group_faces"
        return prefs(context).getInt(key, YoloFaceConstants.DEFAULT_MIN_GROUP_FACES).coerceIn(1, 20)
    }

    fun setMinGroupFaces(context: Context, engineId: String = getActiveEngine(context), value: Int) {
        val key = "${keyPrefix(engineId)}_min_group_faces"
        val clamped = value.coerceIn(1, 20)
        val prev = prefs(context).getInt(key, YoloFaceConstants.DEFAULT_MIN_GROUP_FACES)
        prefs(context).edit().putInt(key, clamped).apply()
        if (prev != clamped) {
            FaceStoreEvents.notifyPeopleUpdated()
        }
    }

    fun isIndexAllFolders(context: Context): Boolean =
        prefs(context).getBoolean(KEY_INDEX_ALL_FOLDERS, true)

    fun setIndexAllFolders(context: Context, allFolders: Boolean) {
        prefs(context).edit().putBoolean(KEY_INDEX_ALL_FOLDERS, allFolders).apply()
    }

    fun getSelectedFolders(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_SELECTED_FOLDERS, emptySet())?.toSet().orEmpty()

    fun setSelectedFolders(context: Context, folders: Set<String>) {
        prefs(context).edit().putStringSet(KEY_SELECTED_FOLDERS, folders.map(::normalizeFolderPath).toSet()).apply()
    }

    fun normalizeFolderPath(raw: String?): String =
        raw.orEmpty().trim().trim('/').replace('\\', '/')

    fun <T> filterMediaForFaceIndexing(
        context: Context,
        items: List<T>,
        relativePathSelector: (T) -> String?
    ): List<T> {
        if (isIndexAllFolders(context)) return items
        val selected = getSelectedFolders(context)
        if (selected.isEmpty()) return items
        return items.filter { normalizeFolderPath(relativePathSelector(it)) in selected }
    }
}
