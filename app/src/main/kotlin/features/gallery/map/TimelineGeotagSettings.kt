package com.amresalehin.emregallery.gallery.map

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TimelineGeotagPrefs(
    val maxAccuracyMeters: Double = 250.0,
    val applyTargetKey: String = "MAP_ONLY",
    val useFileTimeFallback: Boolean = false,
    val allowBoundaryExtrapolation: Boolean = false
)

/**
 * Persisted defaults for Google Timeline geotagging, shared between
 * Settings -> Metadata and the Photo Map Timeline import flow.
 */
object TimelineGeotagSettings {
    private const val PREFS_NAME = "timeline_geotag_settings"
    private const val KEY_MAX_ACCURACY_METERS = "max_accuracy_meters"
    private const val KEY_APPLY_TARGET = "apply_target"
    private const val KEY_USE_FILE_TIME_FALLBACK = "use_file_time_fallback"
    private const val KEY_ALLOW_BOUNDARY_EXTRAPOLATION = "allow_boundary_extrapolation"

    private val VALID_TARGETS = setOf("MAP_ONLY", "SIDECAR_ONLY", "SMART_AUTO", "EMBEDDED_ONLY")

    @Volatile
    private var loaded = false

    private val _state = MutableStateFlow(TimelineGeotagPrefs())
    val state: StateFlow<TimelineGeotagPrefs> = _state.asStateFlow()

    fun ensureLoaded(context: Context): TimelineGeotagPrefs {
        if (loaded) return _state.value
        synchronized(this) {
            if (loaded) return _state.value
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val maxAcc = prefs.getFloat(KEY_MAX_ACCURACY_METERS, 250f).toDouble()
                .takeIf { it in 50.0..5000.0 } ?: 250.0
            val target = prefs.getString(KEY_APPLY_TARGET, "MAP_ONLY")
                ?.takeIf { it in VALID_TARGETS } ?: "MAP_ONLY"
            val useFileTime = prefs.getBoolean(KEY_USE_FILE_TIME_FALLBACK, false)
            val allowBoundary = prefs.getBoolean(KEY_ALLOW_BOUNDARY_EXTRAPOLATION, false)
            val snapshot = TimelineGeotagPrefs(
                maxAccuracyMeters = maxAcc,
                applyTargetKey = target,
                useFileTimeFallback = useFileTime,
                allowBoundaryExtrapolation = allowBoundary
            )
            _state.value = snapshot
            loaded = true
            return snapshot
        }
    }

    fun setMaxAccuracyMeters(context: Context, meters: Double) {
        val current = ensureLoaded(context)
        val clamped = meters.coerceIn(50.0, 5000.0)
        if (current.maxAccuracyMeters == clamped) return
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat(KEY_MAX_ACCURACY_METERS, clamped.toFloat())
            .apply()
        _state.value = current.copy(maxAccuracyMeters = clamped)
    }

    fun setApplyTargetKey(context: Context, targetKey: String) {
        val current = ensureLoaded(context)
        val normalized = targetKey.takeIf { it in VALID_TARGETS } ?: "MAP_ONLY"
        if (current.applyTargetKey == normalized) return
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APPLY_TARGET, normalized)
            .apply()
        _state.value = current.copy(applyTargetKey = normalized)
    }

    fun setUseFileTimeFallback(context: Context, enabled: Boolean) {
        val current = ensureLoaded(context)
        if (current.useFileTimeFallback == enabled) return
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_USE_FILE_TIME_FALLBACK, enabled)
            .apply()
        _state.value = current.copy(useFileTimeFallback = enabled)
    }

    fun setAllowBoundaryExtrapolation(context: Context, enabled: Boolean) {
        val current = ensureLoaded(context)
        if (current.allowBoundaryExtrapolation == enabled) return
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ALLOW_BOUNDARY_EXTRAPOLATION, enabled)
            .apply()
        _state.value = current.copy(allowBoundaryExtrapolation = enabled)
    }
}
