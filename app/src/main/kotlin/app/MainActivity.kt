package com.amresalehin.emre

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.amresalehin.emre.core.preferences.PreferencesRepository
import com.amresalehin.emre.navigation.EmreApp
import com.amresalehin.emre.core.ui.EmreTheme
import com.amresalehin.emre.core.ui.applyEmreWindowTheme
import com.amresalehin.emre.core.ui.resolveEmreDarkTheme
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import com.amresalehin.emre.ai.indexing.service.*
import com.amresalehin.emre.widgets.WidgetIntent
import com.amresalehin.emre.widgets.WidgetTargetOpenRequest

class MainActivity : FragmentActivity() {
    private val incomingBrowserRequest = mutableStateOf<BrowserTabOpenRequest?>(null)
    private var nextBrowserRequestId = 0L
    private val incomingNotificationTargetRequest = mutableStateOf<NotificationTargetOpenRequest?>(null)
    private var nextNotificationTargetRequestId = 0L
    private val incomingAskEmreRequest = mutableStateOf<AskEmreOpenRequest?>(null)
    private var nextAskEmreRequestId = 0L
    private val incomingWidgetTargetRequest = mutableStateOf<WidgetTargetOpenRequest?>(null)
    private var nextWidgetTargetRequestId = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyMaximumRefreshRate()
        handleBrowserOpenIntent(intent)
        handleNotificationTargetIntent(intent)
        handleAskEmreIntent(intent)
        handleWidgetTargetIntent(intent)

        val preferences = PreferencesRepository.getInstance(applicationContext)
        val themeFlow = preferences.theme.catch { error ->
            Log.e("MainActivity", "Unable to read saved theme; using system theme", error)
            emit("system")
        }
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        // Paint the saved theme before the first Compose frame. DataStore is still
        // collected below and will correct the bars if the snapshot is stale.
        applyEmreWindowTheme(
            window = window,
            darkTheme = resolveEmreDarkTheme(LaunchState.theme, systemDark)
        )

        setContent {
            val theme by themeFlow.collectAsStateWithLifecycle(initialValue = LaunchState.theme)
            LaunchedEffect(theme) {
                if (LaunchState.theme != theme) {
                    LaunchState.persistTheme(applicationContext, theme)
                }
            }
            EmreTheme(theme = theme, window = window) {
                EmreApp(
                    externalBrowserOpenRequest = incomingBrowserRequest.value,
                    onExternalBrowserOpenRequestConsumed = { requestId ->
                        if (incomingBrowserRequest.value?.requestId == requestId) {
                            incomingBrowserRequest.value = null
                        }
                    },
                    externalNotificationTargetRequest = incomingNotificationTargetRequest.value,
                    onExternalNotificationTargetConsumed = { requestId ->
                        if (incomingNotificationTargetRequest.value?.requestId == requestId) {
                            incomingNotificationTargetRequest.value = null
                        }
                    },
                    externalAskEmreRequest = incomingAskEmreRequest.value,
                    onExternalAskEmreRequestConsumed = { requestId ->
                        if (incomingAskEmreRequest.value?.requestId == requestId) {
                            incomingAskEmreRequest.value = null
                        }
                        LaunchState.consumeAskEmreRequest(requestId)
                    },
                    externalWidgetTargetRequest = incomingWidgetTargetRequest.value,
                    onExternalWidgetTargetConsumed = { requestId ->
                        if (incomingWidgetTargetRequest.value?.requestId == requestId) {
                            incomingWidgetTargetRequest.value = null
                        }
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyMaximumRefreshRate()
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            IndexingForegroundService.resumePendingTimeoutTasksIfAny(applicationContext)
        }
    }

    override fun onDestroy() {
        if (!isChangingConfigurations) {
            val appCtx = applicationContext
            kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
            ).launch {
                runCatching {
                    com.amresalehin.emre.browser.web.BrowserBlobCaptureStore.pruneUnusedCaptures(
                        context = appCtx,
                        minAgeMillis = 60_000L
                    )
                }
                runCatching {
                    com.amresalehin.emre.gallery.locked.VaultCrypto.pruneTempFiles(
                        context = appCtx,
                        minAgeMillis = 60_000L
                    )
                }
            }
        }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyMaximumRefreshRate()
    }

    private fun applyMaximumRefreshRate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.setFrameRatePowerSavingsBalanced(false)
            window.setFrameRateBoostOnTouchEnabled(true)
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
        val params = window.attributes
        if (params.preferredDisplayModeId == maximumMode.modeId) return
        params.preferredDisplayModeId = maximumMode.modeId
        window.attributes = params
        Log.i(
            "MainActivity",
            "Requested maximum refresh mode: " + maximumMode.refreshRate + "Hz (" +
                maximumMode.physicalWidth + "x" + maximumMode.physicalHeight +
                ", modeId=" + maximumMode.modeId + ")"
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleBrowserOpenIntent(intent)
        handleNotificationTargetIntent(intent)
        handleAskEmreIntent(intent)
        handleWidgetTargetIntent(intent)
    }

    private fun handleNotificationTargetIntent(intent: Intent?) {
        if (intent?.action != AppNotifications.ACTION_OPEN_NOTIFICATION_TARGET) return
        val target = intent.getStringExtra(AppNotifications.EXTRA_NOTIFICATION_TARGET)?.trim().orEmpty()
        if (target.isBlank()) return
        incomingNotificationTargetRequest.value = NotificationTargetOpenRequest(
            requestId = ++nextNotificationTargetRequestId,
            target = target
        )
        intent.removeExtra(AppNotifications.EXTRA_NOTIFICATION_TARGET)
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

    private fun handleAskEmreIntent(intent: Intent?) {
        val parsed = AskEmreIntent.parse(intent, ++nextAskEmreRequestId)
        if (parsed != null) {
            incomingAskEmreRequest.value = LaunchState.stageAskEmreRequest(parsed)
            intent?.let(AskEmreIntent::clearExtras)
        } else if (incomingAskEmreRequest.value == null) {
            LaunchState.pendingAskEmreRequest?.let { staged ->
                incomingAskEmreRequest.value = staged
            }
        }
    }

    private fun handleWidgetTargetIntent(intent: Intent?) {
        val parsed = WidgetIntent.parse(intent, ++nextWidgetTargetRequestId) ?: return
        incomingWidgetTargetRequest.value = parsed
        intent?.let(WidgetIntent::clearExtras)
    }
}
