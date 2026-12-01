package com.amresalehin.emregallery

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.app.PictureInPictureParams
import android.util.Rational
import android.content.res.Configuration
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.ui.GalleryApp
import com.amresalehin.emregallery.ui.theme.EmreGalleryTheme
import com.amresalehin.emregallery.ui.theme.applyEmreGalleryWindowTheme
import com.amresalehin.emregallery.ui.theme.resolveEmreGalleryDarkTheme
import android.util.Log
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    private val incomingBrowserRequest = mutableStateOf<BrowserTabOpenRequest?>(null)
    private var nextBrowserRequestId = 0L
    private var pictureInPictureRequestHandler: (() -> Unit)? = null
    val pictureInPictureModeState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Keep this window on a stable refresh-rate policy. Android 15 QPR1+
        // enables adaptive refresh rate and touch boost by default on supported devices.
        applyMaximumRefreshRate()
        handleBrowserOpenIntent(intent)

        val preferences = PreferencesRepository(applicationContext)
        val themeFlow = preferences.theme.catch { error ->
            // A corrupt/unreadable preference file must not prevent the gallery from
            // launching. DataStore's corruption handler normally supplies this fallback.
            Log.e("MainActivity", "Unable to read saved theme; using system theme", error)
            emit("system")
        }

        lifecycleScope.launch {
            // Resolve the persisted selection before the first Compose frame. Starting
            // with "system" here would briefly replace an explicit light/dark selection
            // with the device theme on every cold launch.
            val initialTheme = themeFlow.first()
            if (isFinishing || isDestroyed) return@launch

            val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            applyEmreGalleryWindowTheme(
                window = window,
                darkTheme = resolveEmreGalleryDarkTheme(initialTheme, systemDark)
            )

            setContent {
                val theme by themeFlow.collectAsStateWithLifecycle(initialValue = initialTheme)
                EmreGalleryTheme(theme = theme, window = window) {
                    GalleryApp(
                        externalBrowserOpenRequest = incomingBrowserRequest.value,
                        onExternalBrowserOpenRequestConsumed = { requestId ->
                            if (incomingBrowserRequest.value?.requestId == requestId) {
                                incomingBrowserRequest.value = null
                            }
                        }
                    )
                }
            }
        }
    }

    fun supportsPictureInPicture(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun setPictureInPictureRequestHandler(handler: (() -> Unit)?) {
        pictureInPictureRequestHandler = handler
    }

    /** Updates Android's PiP entry policy while a video is actively rendering. */
    fun updatePictureInPictureParams(
        videoWidth: Int,
        videoHeight: Int,
        autoEnterEnabled: Boolean
    ) {
        if (!supportsPictureInPicture()) return
        runCatching {
            val builder = PictureInPictureParams.Builder()
                .setAspectRatio(pictureInPictureAspectRatio(videoWidth, videoHeight))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(autoEnterEnabled)
                builder.setSeamlessResizeEnabled(true)
            }
            setPictureInPictureParams(builder.build())
        }.onFailure {
            Log.w("MainActivity", "Unable to update picture-in-picture parameters", it)
        }
    }

    /** Manual PiP entry, also used as the fallback on Android 8–11. */
    fun enterPictureInPicture(videoWidth: Int, videoHeight: Int) {
        if (!supportsPictureInPicture() || isFinishing || isDestroyed || isInPictureInPictureMode) return
        runCatching {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(pictureInPictureAspectRatio(videoWidth, videoHeight))
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setAutoEnterEnabled(false)
                        setSeamlessResizeEnabled(true)
                    }
                }
                .build()
            enterPictureInPictureMode(params)
        }.onFailure {
            Log.w("MainActivity", "Unable to enter picture-in-picture mode", it)
        }
    }

    private fun pictureInPictureAspectRatio(videoWidth: Int, videoHeight: Int): Rational {
        val (numerator, denominator) =
            com.amresalehin.emregallery.safePictureInPictureAspectRatio(videoWidth, videoHeight)
        return Rational(numerator, denominator)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ uses the auto-enter flag set while playback is active.
        // Older supported versions enter PiP from this lifecycle callback.
        if (supportsPictureInPicture() &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            !isInPictureInPictureMode
        ) {
            pictureInPictureRequestHandler?.invoke()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pictureInPictureModeState.value = isInPictureInPictureMode
    }

    override fun onResume() {
        super.onResume()
        applyMaximumRefreshRate()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyMaximumRefreshRate()
    }

    /**
     * Requests the fastest refresh mode supported at the display's current resolution.
     * Android retains final control and may reject the preference for system-level reasons.
     */
    private fun applyMaximumRefreshRate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // Prevent Android's adaptive power-saving policy and touch boost
            // from varying the refresh rate while this app's window is visible.
            window.setFrameRatePowerSavingsBalanced(false)
            window.setFrameRateBoostOnTouchEnabled(false)
        }

        val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay
        } ?: return

        val supportedModes = currentDisplay.supportedModes
        val currentMode = currentDisplay.mode
        val sameResolutionModes = supportedModes.filter { mode ->
            mode.physicalWidth == currentMode.physicalWidth &&
                mode.physicalHeight == currentMode.physicalHeight
        }
        val candidateModes = sameResolutionModes.ifEmpty { supportedModes.toList() }
        val maximumMode = candidateModes.maxByOrNull { it.refreshRate } ?: return

        // Avoid repeatedly updating identical window attributes on focus changes.
        val params = window.attributes
        if (params.preferredDisplayModeId == maximumMode.modeId) return

        params.preferredDisplayModeId = maximumMode.modeId
        window.attributes = params

        Log.i(
            "MainActivity",
            "Requested maximum refresh mode: ${maximumMode.refreshRate}Hz " +
                "(${maximumMode.physicalWidth}x${maximumMode.physicalHeight}, modeId=${maximumMode.modeId})"
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleBrowserOpenIntent(intent)
    }

    private fun handleBrowserOpenIntent(intent: Intent?) {
        if (intent?.action != BrowserTabIntent.ACTION_OPEN_TAB) return
        val rawUrl = intent.getStringExtra(BrowserTabIntent.EXTRA_URL)?.trim().orEmpty()
        if (rawUrl.isBlank()) return

        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return
        val scheme = uri.scheme
        if ((!scheme.equals("http", ignoreCase = true) && !scheme.equals("https", ignoreCase = true)) || uri.host.isNullOrBlank()) return

        incomingBrowserRequest.value = BrowserTabOpenRequest(
            requestId = ++nextBrowserRequestId,
            url = rawUrl
        )
        intent.removeExtra(BrowserTabIntent.EXTRA_URL)
    }

}


