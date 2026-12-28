package com.amresalehin.emregallery.gallery.viewer.pip

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.Rational
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import com.amresalehin.emregallery.gallery.viewer.VideoPlayerControlsBar
import com.amresalehin.emregallery.gallery.viewer.VideoPlayerSurface
import com.amresalehin.emregallery.gallery.viewer.ViewerVideoState
import com.amresalehin.emregallery.gallery.viewer.mediaPrefersPortraitOrientation
import com.amresalehin.emregallery.core.ui.EmreTheme
import com.amresalehin.emregallery.core.ui.applyEmreGalleryWindowTheme
import kotlin.math.roundToInt
import com.amresalehin.emregallery.*
import com.amresalehin.emregallery.ai.indexing.service.*
import com.amresalehin.emregallery.R

/**
 * Dedicated Picture-in-Picture host Activity running in its own task affinity so
 * [MainActivity] remains completely usable while a video plays in native Android PiP.
 */
class PlayerPipActivity : FragmentActivity() {

    private var activePayload by mutableStateOf<PipPlaybackSession.Payload?>(null)
    private var isInPipMode by mutableStateOf(false)
    private var pipContainerBounds: Rect? = null
    private var pendingInitialPipEntry = false

    private var mediaSession: MediaSession? = null
    private var pipReceiverRegistered = false

    private val pipControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_PIP_CONTROL) return
            val state = activePayload?.state ?: return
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
        applyEmreGalleryWindowTheme(window = window, darkTheme = true)

        if (!supportsPictureInPicture()) {
            finishAndRemoveTask()
            return
        }

        val sessionId = intent?.getLongExtra(EXTRA_SESSION_ID, 0L) ?: 0L
        val payload = PipPlaybackSession.consume(sessionId, allowReclaim = savedInstanceState != null)
        if (payload == null) {
            finishAndRemoveTask()
            return
        }

        adoptPayload(payload)
        registerPipControlReceiver()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
            isInPipMode = true
        }

        setContent {
            EmreTheme(theme = "dark", window = window) {
                val currentPayload = activePayload
                if (currentPayload != null) {
                    PlayerPipHostScreen(
                        payload = currentPayload,
                        isInPipMode = isInPipMode,
                        onContainerBoundsChanged = { bounds ->
                            if (pipContainerBounds != bounds) {
                                pipContainerBounds = bounds
                                updatePictureInPictureParams()
                            }
                        },
                        onPlaybackStateChanged = {
                            updateMediaSessionPlaybackState(currentPayload.state)
                            updatePictureInPictureParams()
                        },
                        onEnterPip = { enterPipNow() },
                        onClose = { finishAndRemoveTask() }
                    )
                }
            }
        }

        pendingInitialPipEntry = !isInPipMode
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, 0L)
        val payload = PipPlaybackSession.consume(sessionId) ?: return
        adoptPayload(payload)
        if (!isInPipMode) {
            pendingInitialPipEntry = true
        }
    }

    private fun adoptPayload(payload: PipPlaybackSession.Payload) {
        val previous = activePayload
        payload.state.isFullscreen = true
        activePayload = payload
        pipContainerBounds = payload.containerBounds?.let(::Rect)
        if (previous != null && previous.state !== payload.state) {
            PipPlaybackSession.release(previous.sessionId)
        }
        ensureMediaSession(payload.state)
        updateMediaSessionPlaybackState(payload.state)
        updatePictureInPictureParams()
    }

    private fun canManuallyEnterPip(state: ViewerVideoState): Boolean =
        state.isVideo &&
            state.isFirstFrameRendered &&
            !state.isPreparing

    private fun shouldAutoEnterPip(state: ViewerVideoState): Boolean =
        supportsPictureInPicture() &&
            shouldAutoEnterPictureInPicture(
                isPlaying = state.isPlaying,
                isFirstFrameRendered = state.isFirstFrameRendered,
                isPreparing = state.isPreparing,
                isAudioOnly = state.isAudioOnly
            )

    private fun enterPipNow(): Boolean {
        val payload = activePayload ?: return false
        if (!supportsPictureInPicture() || isFinishing || isDestroyed || isInPipMode) return false
        if (!canManuallyEnterPip(payload.state)) return false
        return runCatching {
            enterPictureInPictureMode(buildPictureInPictureParams(payload))
        }.onFailure {
            Log.w(TAG, "Unable to enter native PiP", it)
        }.getOrDefault(false)
    }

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

    private fun buildPictureInPictureParams(payload: PipPlaybackSession.Payload): PictureInPictureParams {
        val state = payload.state
        val geometry = resolvePictureInPictureVideoGeometry(
            stateWidth = state.videoWidth,
            stateHeight = state.videoHeight,
            stateRotationDegrees = state.videoRotationDegrees,
            fallbackWidth = payload.videoWidth,
            fallbackHeight = payload.videoHeight,
            fallbackRotationDegrees = payload.videoRotationDegrees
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
                            shouldAutoEnterPip(state)
                    )
                }
            }
            .build()
    }

    private fun updatePictureInPictureParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isFinishing || isDestroyed) return
        val payload = activePayload ?: return
        runCatching {
            setPictureInPictureParams(buildPictureInPictureParams(payload))
        }.onFailure {
            Log.w(TAG, "Unable to update native PiP parameters", it)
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
                        val current = activePayload?.state ?: state
                        if (!current.isPlaying) current.togglePlayPause()
                        updateMediaSessionPlaybackState(current)
                        updatePictureInPictureParams()
                    }

                    override fun onPause() {
                        val current = activePayload?.state ?: state
                        if (current.isPlaying) current.togglePlayPause()
                        updateMediaSessionPlaybackState(current)
                        updatePictureInPictureParams()
                    }

                    override fun onSeekTo(pos: Long) {
                        val current = activePayload?.state ?: state
                        current.seekTo(pos)
                        updateMediaSessionPlaybackState(current)
                    }

                    override fun onFastForward() {
                        val current = activePayload?.state ?: state
                        current.seekBy(10_000L)
                        updateMediaSessionPlaybackState(current)
                    }

                    override fun onRewind() {
                        val current = activePayload?.state ?: state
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
                    if (state.isPlaying) state.playbackSpeed else 0f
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
        if (isInPictureInPictureMode) {
            pendingInitialPipEntry = false
        }
        if (shouldFinishPipActivityOnModeChange(
                isInPictureInPictureMode = isInPictureInPictureMode,
                isLifecycleAtLeastStarted = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            )
        ) {
            activePayload?.state?.pauseForLifecycle()
            finishAndRemoveTask()
            return
        }
        updatePictureInPictureParams()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            !isInPipMode &&
            activePayload?.state?.let(::shouldAutoEnterPip) == true
        ) {
            enterPipNow()
        }
    }

    override fun onResume() {
        super.onResume()
        if (pendingInitialPipEntry && !isInPipMode) {
            pendingInitialPipEntry = false
            enterPipNow()
        }
        updatePictureInPictureParams()
    }

    override fun onPause() {
        super.onPause()
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
        if (!pendingInitialPipEntry && shouldPausePlaybackForLifecycle(inPip, isInMultiWindowMode)) {
            activePayload?.state?.pauseForLifecycle()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            activePayload?.state?.pauseForLifecycle()
        }
    }

    override fun onDestroy() {
        unregisterPipControlReceiver()
        releaseMediaSession()
        if (!isChangingConfigurations) {
            val payloadToRelease = activePayload
            activePayload = null
            if (payloadToRelease != null) {
                PipPlaybackSession.release(payloadToRelease.sessionId)
            }
        }
        super.onDestroy()
    }

    @Composable
    private fun PlayerPipHostScreen(
        payload: PipPlaybackSession.Payload,
        isInPipMode: Boolean,
        onContainerBoundsChanged: (Rect) -> Unit,
        onPlaybackStateChanged: () -> Unit,
        onEnterPip: () -> Unit,
        onClose: () -> Unit
    ) {
        val videoState = payload.state
        var showControls by remember { mutableStateOf(true) }
        val prefersPortrait = remember(
            payload.sessionId,
            payload.videoWidth,
            payload.videoHeight,
            payload.videoRotationDegrees,
            videoState.videoWidth,
            videoState.videoHeight,
            videoState.videoRotationDegrees
        ) {
            val geometry = resolvePictureInPictureVideoGeometry(
                stateWidth = videoState.videoWidth,
                stateHeight = videoState.videoHeight,
                stateRotationDegrees = videoState.videoRotationDegrees,
                fallbackWidth = payload.videoWidth,
                fallbackHeight = payload.videoHeight,
                fallbackRotationDegrees = payload.videoRotationDegrees
            )
            mediaPrefersPortraitOrientation(
                geometry.width,
                geometry.height,
                geometry.rotationDegrees
            )
        }
        var isPortraitOrientation by remember(payload.sessionId, prefersPortrait) {
            mutableStateOf(prefersPortrait)
        }

        LaunchedEffect(
            videoState.isPlaying,
            videoState.isFirstFrameRendered,
            videoState.isPreparing,
            videoState.isAudioOnly,
            videoState.videoWidth,
            videoState.videoHeight,
            videoState.videoRotationDegrees
        ) {
            onPlaybackStateChanged()
        }

        DisposableEffect(isInPipMode) {
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            if (isInPipMode) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            } else {
                isPortraitOrientation = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                insetsController.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                insetsController.hide(WindowInsetsCompat.Type.systemBars())
            }
            onDispose {
                insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onGloballyPositioned { coords ->
                    val b = coords.boundsInWindow()
                    if (!b.isEmpty) {
                        onContainerBoundsChanged(
                            Rect(
                                b.left.roundToInt(),
                                b.top.roundToInt(),
                                b.right.roundToInt(),
                                b.bottom.roundToInt()
                            )
                        )
                    }
                }
                .then(
                    if (!isInPipMode) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showControls = !showControls }
                    } else {
                        Modifier
                    }
                )
        ) {
            VideoPlayerSurface(
                videoState = videoState,
                modifier = Modifier.fillMaxSize()
            )

            if (!isInPipMode && showControls) {
                val actionSurface = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)
                val actionContent = MaterialTheme.colorScheme.onSurface

                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(16.dp)
                        .size(44.dp)
                        .background(actionSurface, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ArrowBack,
                        contentDescription = "Close player",
                        tint = actionContent,
                        modifier = Modifier.size(24.dp)
                    )
                }

                IconButton(
                    onClick = {
                        val nextPortrait = !isPortraitOrientation
                        isPortraitOrientation = nextPortrait
                        requestedOrientation = if (nextPortrait) {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(16.dp)
                        .size(44.dp)
                        .background(actionSurface, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ScreenRotation,
                        contentDescription = if (isPortraitOrientation) {
                            "Switch to landscape"
                        } else {
                            "Switch to portrait"
                        },
                        tint = actionContent,
                        modifier = Modifier.size(24.dp)
                    )
                }

                VideoPlayerControlsBar(
                    videoState = videoState,
                    onEnterPictureInPicture = if (canManuallyEnterPip(videoState)) onEnterPip else null,
                    onExitFullscreen = onClose,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 16.dp)
                )
            }
        }
    }

    companion object {
        private const val TAG = "PlayerPipActivity"
        private const val EXTRA_SESSION_ID = "com.amresalehin.emregallery.extra.PIP_SESSION_ID"
        private const val ACTION_PIP_CONTROL = "com.amresalehin.emregallery.action.PIP_CONTROL"
        private const val EXTRA_CONTROL_TYPE = "com.amresalehin.emregallery.extra.PIP_CONTROL_TYPE"
        private const val CONTROL_PLAY_PAUSE = 1
        private const val CONTROL_REWIND_10 = 2
        private const val CONTROL_FORWARD_10 = 3

        fun createIntent(context: Context, sessionId: Long): Intent =
            Intent(context, PlayerPipActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                putExtra(EXTRA_SESSION_ID, sessionId)
            }
    }
}
