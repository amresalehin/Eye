package com.amresalehin.emregallery

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.Rational
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.ui.GalleryApp
import com.amresalehin.emregallery.ui.ViewerVideoState
import com.amresalehin.emregallery.ui.theme.EmreGalleryTheme
import com.amresalehin.emregallery.ui.theme.applyEmreGalleryWindowTheme
import com.amresalehin.emregallery.ui.theme.resolveEmreGalleryDarkTheme
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val incomingBrowserRequest = mutableStateOf<BrowserTabOpenRequest?>(null)
    private var nextBrowserRequestId = 0L
    private val incomingNotificationTargetRequest = mutableStateOf<NotificationTargetOpenRequest?>(null)
    private var nextNotificationTargetRequestId = 0L
    private var pictureInPictureRequestHandler: (() -> Unit)? = null
    private var suppressNextUserLeaveAutoPip = false

    var isInPipMode by mutableStateOf(false)
        private set

    private var activePipPlaybackState: ViewerVideoState? = null
    private var pipVideoWidth = 16
    private var pipVideoHeight = 9
    private var pipVideoRotationDegrees = 0
    private var pipContainerBounds: Rect? = null
    private var mediaSession: MediaSession? = null
    private var pipReceiverRegistered = false

    private val pipControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_PIP_CONTROL) return
            val state = activePipPlaybackState ?: return
            when (intent.getIntExtra(EXTRA_CONTROL_TYPE, 0)) {
                CONTROL_PLAY_PAUSE -> state.togglePlayPause()
                CONTROL_REWIND_10 -> state.seekBy(-10_000L)
                CONTROL_FORWARD_10 -> state.seekBy(10_000L)
            }
            updateMediaSessionPlaybackState(state)
            updatePictureInPictureParams()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
            isInPipMode = true
        }
        registerPipControlReceiver()
        applyMaximumRefreshRate()
        handleBrowserOpenIntent(intent)
        handleNotificationTargetIntent(intent)

        val preferences = PreferencesRepository.getInstance(applicationContext)
        val themeFlow = preferences.theme.catch { error ->
            Log.e("MainActivity", "Unable to read saved theme; using system theme", error)
            emit("system")
        }
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        // Paint the saved theme before the first Compose frame. DataStore is still
        // collected below and will correct the bars if the snapshot is stale.
        applyEmreGalleryWindowTheme(
            window = window,
            darkTheme = resolveEmreGalleryDarkTheme(LaunchState.theme, systemDark)
        )

        setContent {
            val theme by themeFlow.collectAsStateWithLifecycle(initialValue = LaunchState.theme)
            LaunchedEffect(theme) {
                if (LaunchState.theme != theme) {
                    LaunchState.persistTheme(applicationContext, theme)
                }
            }
            EmreGalleryTheme(theme = theme, window = window) {
                GalleryApp(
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
                    }
                )
            }
        }
    }

    fun supportsPictureInPicture(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun setPictureInPictureRequestHandler(handler: (() -> Unit)?) {
        pictureInPictureRequestHandler = handler
    }

    fun suppressNextUserLeaveAutoPip() {
        suppressNextUserLeaveAutoPip = true
        updatePictureInPictureParams()
    }

    /**
     * Publishes the mounted viewer's state to this Activity. PiP is a native
     * multi-window state of MainActivity; the same ViewerScreen and player surface
     * remain attached throughout entry, expansion and dismissal.
     */
    fun updatePictureInPicturePlayback(
        state: ViewerVideoState,
        videoWidth: Int,
        videoHeight: Int,
        videoRotationDegrees: Int,
        containerBounds: Rect?
    ) {
        if (!supportsPictureInPicture() || isFinishing || isDestroyed || !state.isVideo) return
        activePipPlaybackState = state
        pipVideoWidth = videoWidth
        pipVideoHeight = videoHeight
        pipVideoRotationDegrees = videoRotationDegrees
        pipContainerBounds = containerBounds?.let(::Rect)
        ensureMediaSession(state)
        updateMediaSessionPlaybackState(state)
        updatePictureInPictureParams()
    }

    fun clearPictureInPicturePlayback(state: ViewerVideoState) {
        if (activePipPlaybackState !== state) return
        activePipPlaybackState = null
        pipContainerBounds = null
        releaseMediaSession()
        updatePictureInPictureParams()
    }

    /** Manual PiP entry supports a ready paused video as well as active playback. */
    fun enterPictureInPicturePlayback(
        state: ViewerVideoState,
        videoWidth: Int,
        videoHeight: Int,
        videoRotationDegrees: Int,
        containerBounds: Rect?
    ): Boolean {
        if (!supportsPictureInPicture() || isFinishing || isDestroyed || isInPipMode) return false
        if (!canManuallyEnterPictureInPicture(state)) return false
        updatePictureInPicturePlayback(
            state,
            videoWidth,
            videoHeight,
            videoRotationDegrees,
            containerBounds
        )
        return runCatching {
            enterPictureInPictureMode(buildPictureInPictureParams(state))
        }.onFailure {
            Log.w("MainActivity", "Unable to enter native PiP", it)
        }.getOrDefault(false)
    }

    private fun canManuallyEnterPictureInPicture(state: ViewerVideoState): Boolean =
        state.isVideo &&
            state.isFirstFrameRendered &&
            !state.isPreparing

    private fun shouldAutomaticallyEnterPictureInPicture(state: ViewerVideoState): Boolean =
        supportsPictureInPicture() &&
            shouldAutoEnterPictureInPicture(
                isPlaying = state.isPlaying,
                isFirstFrameRendered = state.isFirstFrameRendered,
                isPreparing = state.isPreparing,
                isAudioOnly = state.isAudioOnly
            )

    private fun buildRemoteAction(controlType: Int, iconRes: Int, title: String): RemoteAction {
        val actionIntent = Intent(ACTION_PIP_CONTROL)
            .setPackage(packageName)
            .putExtra(EXTRA_CONTROL_TYPE, controlType)
        val pendingIntent = PendingIntent.getBroadcast(
            this,
            controlType,
            actionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return RemoteAction(
            Icon.createWithResource(this, iconRes),
            title,
            title,
            pendingIntent
        )
    }

    private fun buildPictureInPictureParams(state: ViewerVideoState): PictureInPictureParams {
        val geometry = resolvePictureInPictureVideoGeometry(
            stateWidth = state.videoWidth,
            stateHeight = state.videoHeight,
            stateRotationDegrees = state.videoRotationDegrees,
            fallbackWidth = pipVideoWidth,
            fallbackHeight = pipVideoHeight,
            fallbackRotationDegrees = pipVideoRotationDegrees
        )
        val (numerator, denominator) = safePictureInPictureAspectRatio(
            geometry.width,
            geometry.height,
            geometry.rotationDegrees
        )
        val fittedSourceRect = pipContainerBounds?.takeIf { !it.isEmpty }?.let { container ->
            val fitted = computeFittedSourceRect(
                containerLeft = container.left,
                containerTop = container.top,
                containerWidth = container.width(),
                containerHeight = container.height(),
                videoWidth = geometry.width,
                videoHeight = geometry.height,
                rotationDegrees = geometry.rotationDegrees
            )
            Rect(fitted.left, fitted.top, fitted.right, fitted.bottom).takeIf { !it.isEmpty }
        }
        val actions = listOf(
            buildRemoteAction(CONTROL_REWIND_10, R.drawable.ic_pip_replay_10, "Rewind 10 seconds"),
            buildRemoteAction(
                CONTROL_PLAY_PAUSE,
                if (state.isPlaying) R.drawable.ic_pip_pause else R.drawable.ic_pip_play,
                if (state.isPlaying) "Pause" else "Play"
            ),
            buildRemoteAction(CONTROL_FORWARD_10, R.drawable.ic_pip_forward_10, "Forward 10 seconds")
        )
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(numerator, denominator))
            .setActions(actions)
            .apply {
                fittedSourceRect?.let { setSourceRectHint(it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setSeamlessResizeEnabled(true)
                    setAutoEnterEnabled(
                        !isInPictureInPictureMode &&
                            !suppressNextUserLeaveAutoPip &&
                            shouldAutomaticallyEnterPictureInPicture(state)
                    )
                }
            }
            .build()
    }

    private fun updatePictureInPictureParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isFinishing || isDestroyed) return
        runCatching {
            val state = activePipPlaybackState
            if (state != null && state.isVideo) {
                // Keep the current PiP ratio and remote actions even in audio-only mode.
                // Automatic PiP entry remains disabled for audio-only playback.
                setPictureInPictureParams(buildPictureInPictureParams(state))
            } else {
                val builder = PictureInPictureParams.Builder()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    builder.setAutoEnterEnabled(false)
                }
                setPictureInPictureParams(builder.build())
            }
        }.onFailure {
            Log.w("MainActivity", "Unable to update native PiP parameters", it)
        }
    }

    private fun registerPipControlReceiver() {
        if (pipReceiverRegistered) return
        ContextCompat.registerReceiver(
            this,
            pipControlReceiver,
            IntentFilter(ACTION_PIP_CONTROL),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        pipReceiverRegistered = true
    }

    private fun unregisterPipControlReceiver() {
        if (!pipReceiverRegistered) return
        runCatching { unregisterReceiver(pipControlReceiver) }
        pipReceiverRegistered = false
    }

    private fun ensureMediaSession(state: ViewerVideoState) {
        if (mediaSession != null) return
        mediaSession = runCatching {
            MediaSession(this, "EmreGalleryPiP").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() {
                        val current = activePipPlaybackState ?: state
                        if (!current.isPlaying) current.togglePlayPause()
                        updateMediaSessionPlaybackState(current)
                    }

                    override fun onPause() {
                        val current = activePipPlaybackState ?: state
                        if (current.isPlaying) current.togglePlayPause()
                        updateMediaSessionPlaybackState(current)
                    }

                    override fun onSeekTo(pos: Long) {
                        val current = activePipPlaybackState ?: state
                        current.seekTo(pos)
                        updateMediaSessionPlaybackState(current)
                    }

                    override fun onFastForward() {
                        val current = activePipPlaybackState ?: state
                        current.seekBy(10_000L)
                        updateMediaSessionPlaybackState(current)
                    }

                    override fun onRewind() {
                        val current = activePipPlaybackState ?: state
                        current.seekBy(-10_000L)
                        updateMediaSessionPlaybackState(current)
                    }
                })
                isActive = true
            }
        }.getOrNull()
    }

    private fun updateMediaSessionPlaybackState(state: ViewerVideoState) {
        val session = mediaSession ?: return
        runCatching {
            val playback = PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_FAST_FORWARD or
                        PlaybackState.ACTION_REWIND
                )
                .setState(
                    if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    state.currentPositionMs(),
                    if (state.isPlaying) 1f else 0f
                )
                .build()
            session.setPlaybackState(playback)
        }
    }

    private fun releaseMediaSession() {
        val session = mediaSession ?: return
        mediaSession = null
        runCatching {
            session.isActive = false
            session.release()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            activePipPlaybackState?.pauseForLifecycle()
        }
        updatePictureInPictureParams()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (suppressNextUserLeaveAutoPip) {
            suppressNextUserLeaveAutoPip = false
            updatePictureInPictureParams()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            supportsPictureInPicture() &&
            !isFinishing &&
            !isDestroyed &&
            activePipPlaybackState?.let(::shouldAutomaticallyEnterPictureInPicture) == true
        ) {
            pictureInPictureRequestHandler?.invoke()
        }
    }

    override fun onResume() {
        super.onResume()
        suppressNextUserLeaveAutoPip = false
        applyMaximumRefreshRate()
        updatePictureInPictureParams()
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            IndexingForegroundService.resumePendingTimeoutTasksIfAny(applicationContext)
        }
    }

    override fun onDestroy() {
        unregisterPipControlReceiver()
        releaseMediaSession()
        activePipPlaybackState = null
        if (!isChangingConfigurations) {
            val appCtx = applicationContext
            kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
            ).launch {
                runCatching {
                    com.amresalehin.emregallery.data.BrowserBlobCaptureStore.pruneUnusedCaptures(
                        context = appCtx,
                        minAgeMillis = 60_000L
                    )
                }
                runCatching {
                    com.amresalehin.emregallery.data.VaultCrypto.pruneTempFiles(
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

    companion object {
        private const val ACTION_PIP_CONTROL = "com.amresalehin.emregallery.action.PIP_CONTROL"
        private const val EXTRA_CONTROL_TYPE = "com.amresalehin.emregallery.extra.PIP_CONTROL_TYPE"
        private const val CONTROL_PLAY_PAUSE = 1
        private const val CONTROL_REWIND_10 = 2
        private const val CONTROL_FORWARD_10 = 3
    }
}
