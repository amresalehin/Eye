package com.amresalehin.emregallery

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
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import com.amresalehin.emregallery.ui.VideoPlayerControlsBar
import com.amresalehin.emregallery.ui.VideoPlayerSurface
import com.amresalehin.emregallery.ui.VideoSeekTapSequence
import com.amresalehin.emregallery.ui.ViewerVideoState
import com.amresalehin.emregallery.ui.mediaPrefersPortraitOrientation
import com.amresalehin.emregallery.ui.theme.EmreGalleryTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Owns the persistent player surface in both PiP and expanded Player Mode.
 * MainActivity remains a normal gallery activity behind this dedicated player activity.
 */
class PlayerPipActivity : FragmentActivity() {
    companion object {
        const val EXTRA_VIDEO_WIDTH = "com.amresalehin.emregallery.extra.PIP_VIDEO_WIDTH"
        const val EXTRA_VIDEO_HEIGHT = "com.amresalehin.emregallery.extra.PIP_VIDEO_HEIGHT"
        const val EXTRA_VIDEO_ROTATION = "com.amresalehin.emregallery.extra.PIP_VIDEO_ROTATION"

        private const val ACTION_PIP_CONTROL = "com.amresalehin.emregallery.action.PIP_CONTROL"
        private const val EXTRA_CONTROL_TYPE = "com.amresalehin.emregallery.extra.PIP_CONTROL_TYPE"
        private const val CONTROL_PLAY_PAUSE = 1
        private const val CONTROL_REWIND_10 = 2
        private const val CONTROL_FORWARD_10 = 3

        private const val STATE_PIP_CONFIRMED = "pip_entry_confirmed"
        private const val CONTROLS_AUTO_HIDE_MS = 3_500L
        private const val NEW_INTENT_PIP_REENTRY_WINDOW_MS = 1_000L
        private const val MEDIA_SESSION_ACTIONS =
            PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_FAST_FORWARD or
                PlaybackState.ACTION_REWIND
    }

    private val playbackStateHolder = mutableStateOf<ViewerVideoState?>(null)
    private val pipModeState = mutableStateOf(false)
    private val pipEntryConfirmedState = mutableStateOf(false)
    private val portraitOverrideState = mutableStateOf<Boolean?>(null)
    private val showControlsState = mutableStateOf(true)
    private val controlsInteractionVersionState = mutableIntStateOf(0)
    private val controlsOverlayOpenState = mutableStateOf(false)
    private var pipEntryAttempted = false
    private var wasInPip = false
    private var originalRequestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var intentVideoWidth = 16
    private var intentVideoHeight = 9
    private var intentVideoRotation = 0
    private var videoPrefersPortrait = false
    private var containerBoundsInWindow: Rect? = null
    private var lastNewIntentWhileInPipUptimeMs = 0L
    private var receiverRegistered = false
    private var mediaSession: MediaSession? = null

    private val pipControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val state = playbackStateHolder.value ?: return
            when (intent.action) {
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    if (state.isPlaying) {
                        state.pauseForLifecycle()
                    }
                }
                ACTION_PIP_CONTROL -> {
                    when (intent.getIntExtra(EXTRA_CONTROL_TYPE, 0)) {
                        CONTROL_PLAY_PAUSE -> state.togglePlayPause()
                        CONTROL_REWIND_10 -> {
                            state.seekBy(-10_000L)
                            updateMediaSessionPlaybackState(state)
                        }
                        CONTROL_FORWARD_10 -> {
                            state.seekBy(10_000L)
                            updateMediaSessionPlaybackState(state)
                        }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        originalRequestedOrientation = requestedOrientation

        val initialState = PictureInPicturePlaybackHandoff.stateForPlayerActivity()
        if (initialState == null) {
            finishAndRemoveTask()
            return
        }
        playbackStateHolder.value = initialState
        if (savedInstanceState != null) {
            pipEntryConfirmedState.value = savedInstanceState.getBoolean(STATE_PIP_CONFIRMED, false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
            pipModeState.value = true
            pipEntryConfirmedState.value = true
            wasInPip = true
        }

        window.setBackgroundDrawableResource(android.R.color.black)
        readVideoDimensionsFromIntent(intent)
        registerPipReceiver()
        initMediaSession(initialState)
        updatePictureInPictureParams()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val currentState = playbackStateHolder.value
                if (currentState?.isFullscreen == true && !isInPictureInPictureMode) {
                    currentState.isFullscreen = false
                    portraitOverrideState.value = null
                } else {
                    finishAndRemoveTask()
                }
            }
        })

        setContent {
            val state = playbackStateHolder.value
            val isInPip by pipModeState
            val pipConfirmed by pipEntryConfirmedState
            val portraitOverride by portraitOverrideState
            val showControls by showControlsState
            val controlsInteractionVersion by controlsInteractionVersionState
            val controlsOverlayOpen by controlsOverlayOpenState
            val touchSlop = LocalViewConfiguration.current.touchSlop.toFloat()

            EmreGalleryTheme(theme = "dark", surfaceColor = Color.Black, window = window) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    if (state != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(state, pipConfirmed, isInPip) {
                                    if (!pipConfirmed || isInPip) return@pointerInput
                                    var lastTapTime = 0L
                                    var lastTapSeekDirection = 0
                                    var pendingSingleTapJob: Job? = null
                                    val seekTapSequence = VideoSeekTapSequence()

                                    coroutineScope {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = true)
                                            val width = size.width.toFloat()
                                            var totalMovementX = 0f
                                            var totalMovementY = 0f
                                            var multiTouch = false
                                            var consumedByChild = false
                                            var longPressTriggered = false
                                            var speedBoostStarted = false

                                            val longPressJob = launch {
                                                delay(500L)
                                                if (!multiTouch && !consumedByChild && totalMovementX <= touchSlop && totalMovementY <= touchSlop) {
                                                    longPressTriggered = true
                                                    speedBoostStarted = true
                                                    state.setPlaybackSpeed(2f)
                                                }
                                            }

                                            try {
                                                while (true) {
                                                    val event = awaitPointerEvent()
                                                    if (event.changes.size > 1) {
                                                        multiTouch = true
                                                        longPressJob.cancel()
                                                        break
                                                    }
                                                    if (event.changes.isEmpty()) break
                                                    val change = event.changes.first()
                                                    if (change.isConsumed) {
                                                        consumedByChild = true
                                                        longPressJob.cancel()
                                                        break
                                                    }
                                                    if (!change.pressed) break
                                                    val delta = change.positionChange()
                                                    totalMovementX += abs(delta.x)
                                                    totalMovementY += abs(delta.y)
                                                    if (totalMovementX > touchSlop || totalMovementY > touchSlop) {
                                                        longPressJob.cancel()
                                                    }
                                                }
                                            } finally {
                                                longPressJob.cancel()
                                                if (speedBoostStarted) {
                                                    state.setPlaybackSpeed(1f)
                                                }
                                            }

                                            if (!multiTouch && !consumedByChild && !longPressTriggered && totalMovementX < touchSlop && totalMovementY < touchSlop) {
                                                val now = down.uptimeMillis
                                                val tapSeekDirection = when {
                                                    width > 0f && down.position.x < width * 0.34f -> -1
                                                    width > 0f && down.position.x > width * 0.66f -> 1
                                                    else -> 0
                                                }
                                                val accumulatedSeekMs = seekTapSequence.addTap(tapSeekDirection, now)
                                                if (accumulatedSeekMs != null) {
                                                    pendingSingleTapJob?.cancel()
                                                    pendingSingleTapJob = null
                                                    state.seekBy(
                                                        deltaMs = tapSeekDirection * 10_000L,
                                                        feedbackAmountMs = accumulatedSeekMs
                                                    )
                                                    lastTapTime = 0L
                                                    lastTapSeekDirection = 0
                                                } else {
                                                    val isDoubleTap = lastTapTime > 0L &&
                                                        now - lastTapTime < 280L &&
                                                        tapSeekDirection != 0 &&
                                                        tapSeekDirection == lastTapSeekDirection
                                                    if (isDoubleTap) {
                                                        pendingSingleTapJob?.cancel()
                                                        pendingSingleTapJob = null
                                                        val initialSeekMs = seekTapSequence.start(tapSeekDirection, now)
                                                        state.seekBy(
                                                            deltaMs = tapSeekDirection * 10_000L,
                                                            feedbackAmountMs = initialSeekMs
                                                        )
                                                        lastTapTime = 0L
                                                        lastTapSeekDirection = 0
                                                    } else {
                                                        lastTapTime = now
                                                        lastTapSeekDirection = tapSeekDirection
                                                        pendingSingleTapJob?.cancel()
                                                        if (tapSeekDirection == 0) {
                                                            showControlsState.value = !showControlsState.value
                                                            if (showControlsState.value) {
                                                                controlsInteractionVersionState.intValue++
                                                            }
                                                        } else {
                                                            pendingSingleTapJob = launch {
                                                                delay(260L)
                                                                showControlsState.value = !showControlsState.value
                                                                if (showControlsState.value) {
                                                                    controlsInteractionVersionState.intValue++
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                .onGloballyPositioned { coords ->
                                    if (isInPip || isInPictureInPictureMode) return@onGloballyPositioned
                                    val bounds = coords.boundsInWindow()
                                    val rect = Rect(
                                        bounds.left.roundToInt(),
                                        bounds.top.roundToInt(),
                                        bounds.right.roundToInt(),
                                        bounds.bottom.roundToInt()
                                    )
                                    if (!rect.isEmpty && containerBoundsInWindow != rect) {
                                        containerBoundsInWindow = rect
                                        updatePictureInPictureParams()
                                    }
                                }
                        ) {
                            VideoPlayerSurface(
                                videoState = state,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        // Only render expanded Player Mode chrome after PiP has been confirmed and
                        // expanded, preventing a 2-frame full-screen controls flash on initial entry.
                        if (pipConfirmed && !isInPip && showControls) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { controlsInteractionVersionState.intValue++ }
                                    )
                                    .statusBarsPadding()
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                IconButton(
                                    onClick = {
                                        if (state.isFullscreen) {
                                            controlsInteractionVersionState.intValue++
                                            state.isFullscreen = false
                                            portraitOverrideState.value = null
                                        } else {
                                            finishAndRemoveTask()
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowBack,
                                        contentDescription = if (state.isFullscreen) "Exit fullscreen" else "Close player",
                                        tint = Color.White
                                    )
                                }

                                if (state.isFullscreen) {
                                    IconButton(
                                        onClick = {
                                            controlsInteractionVersionState.intValue++
                                            val currentPortrait = portraitOverride ?: videoPrefersPortrait
                                            portraitOverrideState.value = !currentPortrait
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ScreenRotation,
                                            contentDescription = if (portraitOverride ?: videoPrefersPortrait) {
                                                "Switch to landscape"
                                            } else {
                                                "Switch to portrait"
                                            },
                                            tint = Color.White
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.padding(20.dp))
                                }
                            }

                            VideoPlayerControlsBar(
                                videoState = state,
                                onEnterPictureInPicture = if (canManuallyEnterPictureInPicture(state)) {
                                    { requestPictureInPicture() }
                                } else {
                                    null
                                },
                                onUserInteraction = { controlsInteractionVersionState.intValue++ },
                                onOverlayOpenChanged = { open -> controlsOverlayOpenState.value = open },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .then(
                                        if (state.isFullscreen) Modifier
                                        else Modifier.navigationBarsPadding()
                                    )
                            )
                        }
                    }
                }
            }

            if (state != null) {
                // Auto-hide expanded Player Mode controls while playing; pause timer while menus, dialogs, or scrubbing are active.
                LaunchedEffect(pipConfirmed, isInPip, showControls, state.isPlaying, controlsInteractionVersion, controlsOverlayOpen) {
                    if (pipConfirmed && !isInPip && showControls && state.isPlaying && !controlsOverlayOpen) {
                        delay(CONTROLS_AUTO_HIDE_MS)
                        showControlsState.value = false
                    }
                }

                // Keep PiP actions, MediaSession state, aspect ratio, and auto-PiP in sync.
                LaunchedEffect(state) {
                    snapshotFlow {
                        PipParamsSnapshot(
                            isPlaying = state.isPlaying,
                            isAudioOnly = state.isAudioOnly,
                            autoEnter = shouldAutomaticallyEnterPictureInPicture(state),
                            videoWidth = state.videoWidth,
                            videoHeight = state.videoHeight,
                            videoRotation = state.videoRotationDegrees,
                            seekVersion = state.seekFeedbackVersion
                        )
                    }.distinctUntilChanged().collect { snapshot ->
                        val geometry = resolvePictureInPictureVideoGeometry(
                            stateWidth = snapshot.videoWidth,
                            stateHeight = snapshot.videoHeight,
                            stateRotationDegrees = snapshot.videoRotation,
                            fallbackWidth = intentVideoWidth,
                            fallbackHeight = intentVideoHeight,
                            fallbackRotationDegrees = intentVideoRotation
                        )
                        if (geometry.width > 0 && geometry.height > 0) {
                            videoPrefersPortrait = mediaPrefersPortraitOrientation(
                                geometry.width,
                                geometry.height,
                                geometry.rotationDegrees
                            )
                        }
                        updateMediaSessionPlaybackState(state)
                        updatePictureInPictureParams()
                    }
                }

                // Restore immersive orientation/system bars only when expanded after PiP confirmation.
                LaunchedEffect(isInPip, pipConfirmed, state.isFullscreen, portraitOverride) {
                    if (isInPip || !pipConfirmed) return@LaunchedEffect

                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    if (state.isFullscreen) {
                        val usePortrait = portraitOverride ?: videoPrefersPortrait
                        requestedOrientation = if (usePortrait) {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        } else {
                            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                        controller.systemBarsBehavior =
                            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        controller.hide(WindowInsetsCompat.Type.systemBars())
                    } else {
                        requestedOrientation = originalRequestedOrientation
                        controller.show(WindowInsetsCompat.Type.systemBars())
                    }
                }

                LaunchedEffect(state) {
                    // Give Compose two frames to attach the already-running Media3 or LibVLC surface.
                    withFrameNanos { }
                    if (!state.isPlaying) {
                        state.nudgePausedSurfaceFrame()
                    }
                    withFrameNanos { }
                    if (!pipEntryConfirmedState.value && !isInPictureInPictureMode) {
                        requestPictureInPicture()
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readVideoDimensionsFromIntent(intent)

        val nextState = PictureInPicturePlaybackHandoff.stateForPlayerActivity() ?: return
        val previousState = playbackStateHolder.value
        if (previousState != null && previousState !== nextState) {
            PictureInPicturePlaybackHandoff.clear(previousState)
            previousState.releasePlayback()
        }

        playbackStateHolder.value = nextState
        portraitOverrideState.value = null
        showControlsState.value = true
        controlsOverlayOpenState.value = false
        controlsInteractionVersionState.intValue++
        containerBoundsInWindow = null
        pipEntryAttempted = false
        updateMediaSessionPlaybackState(nextState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode) {
            pipModeState.value = true
            pipEntryConfirmedState.value = true
            wasInPip = true
            lastNewIntentWhileInPipUptimeMs = SystemClock.uptimeMillis()
            PictureInPicturePlaybackHandoff.notifyEntered(nextState)
            updatePictureInPictureParams()
        } else {
            lastNewIntentWhileInPipUptimeMs = 0L
            pipEntryConfirmedState.value = false
            updatePictureInPictureParams()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PIP_CONFIRMED, pipEntryConfirmedState.value)
    }

    override fun onResume() {
        super.onResume()
        if (!isInPictureInPictureMode) {
            wasInPip = false
        }
    }

    private fun readVideoDimensionsFromIntent(sourceIntent: Intent) {
        intentVideoWidth = sourceIntent.getIntExtra(EXTRA_VIDEO_WIDTH, 16)
        intentVideoHeight = sourceIntent.getIntExtra(EXTRA_VIDEO_HEIGHT, 9)
        intentVideoRotation = sourceIntent.getIntExtra(EXTRA_VIDEO_ROTATION, 0)
        videoPrefersPortrait = mediaPrefersPortraitOrientation(
            intentVideoWidth,
            intentVideoHeight,
            intentVideoRotation
        )
    }

    private fun initMediaSession(initialState: ViewerVideoState) {
        if (mediaSession != null) return
        mediaSession = runCatching {
            MediaSession(this, "EmreGalleryPip").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() {
                        val state = playbackStateHolder.value ?: return
                        if (!state.isPlaying) state.togglePlayPause()
                    }

                    override fun onPause() {
                        val state = playbackStateHolder.value ?: return
                        if (state.isPlaying) state.togglePlayPause()
                    }

                    override fun onSeekTo(pos: Long) {
                        val state = playbackStateHolder.value ?: return
                        state.seekTo(pos)
                        updateMediaSessionPlaybackState(state)
                    }

                    override fun onFastForward() {
                        val state = playbackStateHolder.value ?: return
                        state.seekBy(10_000L)
                        updateMediaSessionPlaybackState(state)
                    }

                    override fun onRewind() {
                        val state = playbackStateHolder.value ?: return
                        state.seekBy(-10_000L)
                        updateMediaSessionPlaybackState(state)
                    }
                })
                isActive = true
            }
        }.getOrNull()
        updateMediaSessionPlaybackState(initialState)
    }

    private fun updateMediaSessionPlaybackState(state: ViewerVideoState) {
        val session = mediaSession ?: return
        runCatching {
            val playbackState = PlaybackState.Builder()
                .setActions(MEDIA_SESSION_ACTIONS)
                .setState(
                    if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    state.currentPositionMs(),
                    if (state.isPlaying) 1f else 0f
                )
                .build()
            session.setPlaybackState(playbackState)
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

    private fun registerPipReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_PIP_CONTROL)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        ContextCompat.registerReceiver(
            this,
            pipControlReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
    }

    private fun unregisterPipReceiver() {
        if (!receiverRegistered) return
        runCatching { unregisterReceiver(pipControlReceiver) }
        receiverRegistered = false
    }

    private fun supportsPictureInPicture(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun canManuallyEnterPictureInPicture(state: ViewerVideoState): Boolean =
        supportsPictureInPicture() &&
            state.isVideo &&
            !state.isAudioOnly &&
            state.isFirstFrameRendered &&
            !state.isPreparing &&
            !state.isHighResolutionPlaybackBlocked &&
            !state.manualTranscodeInProgress

    private fun shouldAutomaticallyEnterPictureInPicture(state: ViewerVideoState): Boolean =
        supportsPictureInPicture() &&
            shouldAutoEnterPictureInPicture(
                isPlaying = state.isPlaying,
                isFirstFrameRendered = state.isFirstFrameRendered,
                isPreparing = state.isPreparing,
                isHighResolutionPlaybackBlocked = state.isHighResolutionPlaybackBlocked,
                manualTranscodeInProgress = state.manualTranscodeInProgress,
                isAudioOnly = state.isAudioOnly
            )

    private fun buildRemoteAction(
        controlType: Int,
        iconRes: Int,
        title: String
    ): RemoteAction {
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
            fallbackWidth = intentVideoWidth,
            fallbackHeight = intentVideoHeight,
            fallbackRotationDegrees = intentVideoRotation
        )
        val (numerator, denominator) = safePictureInPictureAspectRatio(
            geometry.width,
            geometry.height,
            geometry.rotationDegrees
        )
        val fittedSourceRect = containerBoundsInWindow?.takeIf { !it.isEmpty }?.let { container ->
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
                    setAutoEnterEnabled(!isInPictureInPictureMode && shouldAutomaticallyEnterPictureInPicture(state))
                }
            }
            .build()
    }

    private fun updatePictureInPictureParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || isFinishing || isDestroyed) return
        val state = playbackStateHolder.value ?: return
        runCatching {
            setPictureInPictureParams(buildPictureInPictureParams(state))
        }.onFailure {
            Log.w("PlayerPipActivity", "Unable to update PiP parameters", it)
        }
    }

    private fun requestPictureInPicture() {
        if (pipEntryAttempted || isFinishing || isDestroyed || isInPictureInPictureMode) return
        val state = playbackStateHolder.value ?: return
        if (!canManuallyEnterPictureInPicture(state)) {
            if (!pipEntryConfirmedState.value) {
                handlePictureInPictureEntryFailure(state)
            }
            return
        }
        pipEntryAttempted = true

        runCatching {
            val entered = enterPictureInPictureMode(buildPictureInPictureParams(state))
            if (!entered && !isInPictureInPictureMode) {
                handlePictureInPictureEntryFailure(state)
            }
        }.onFailure {
            Log.w("PlayerPipActivity", "Unable to enter PiP mode", it)
            handlePictureInPictureEntryFailure(state)
        }
    }

    private fun handlePictureInPictureEntryFailure(state: ViewerVideoState) {
        pipEntryAttempted = false
        if (!pipEntryConfirmedState.value) {
            // Initial handoff failed: let the original ViewerScreen reclaim its VLC surface.
            PictureInPicturePlaybackHandoff.notifyFailed(state)
            finishAndRemoveTask()
        } else {
            // A later re-entry attempt must not destroy the already-working expanded player.
            updatePictureInPictureParams()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipModeState.value = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            wasInPip = true
            pipEntryAttempted = false
            if (!pipEntryConfirmedState.value) {
                pipEntryConfirmedState.value = true
                playbackStateHolder.value?.let(PictureInPicturePlaybackHandoff::notifyEntered)
            }
        } else {
            pipEntryAttempted = false
            // On Android 11+, dismissing PiP transitions to CREATED before this callback.
            if (lifecycle.currentState == Lifecycle.State.CREATED) {
                lastNewIntentWhileInPipUptimeMs = 0L
                playbackStateHolder.value?.pauseForLifecycle()
                finishAndRemoveTask()
                return
            }
            // If Android expanded the singleTask PiP activity as a side effect of handing off
            // a new video via onNewIntent, immediately re-enter PiP with the updated aspect ratio.
            val now = SystemClock.uptimeMillis()
            if (lastNewIntentWhileInPipUptimeMs > 0L &&
                now - lastNewIntentWhileInPipUptimeMs <= NEW_INTENT_PIP_REENTRY_WINDOW_MS
            ) {
                lastNewIntentWhileInPipUptimeMs = 0L
                showControlsState.value = false
                window.decorView.post {
                    if (!isFinishing && !isDestroyed && !isInPictureInPictureMode) {
                        requestPictureInPicture()
                    }
                }
                return
            }
            lastNewIntentWhileInPipUptimeMs = 0L
            showControlsState.value = true
            controlsInteractionVersionState.intValue++
            val currentState = playbackStateHolder.value
            if (currentState != null && !currentState.isPlaying) {
                window.decorView.post {
                    if (!isFinishing && !isDestroyed && !isInPictureInPictureMode && !currentState.isPlaying) {
                        currentState.nudgePausedSurfaceFrame()
                    }
                }
            }
        }
        updatePictureInPictureParams()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            !isInPictureInPictureMode &&
            playbackStateHolder.value?.let(::shouldAutomaticallyEnterPictureInPicture) == true
        ) {
            pipEntryAttempted = false
            requestPictureInPicture()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            // Pause when backgrounded, screen-locked, or dismissed from PiP.
            playbackStateHolder.value?.pauseForLifecycle()
            if (wasInPip && !isInPictureInPictureMode && !isFinishing) {
                // On API 26–29, onPictureInPictureModeChanged(false) can fire while still
                // STARTED just before onStop(); finish now so LibVLC is released.
                finishAndRemoveTask()
            }
        }
    }

    override fun onDestroy() {
        unregisterPipReceiver()
        releaseMediaSession()
        runCatching {
            WindowCompat.getInsetsController(window, window.decorView)
                .show(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = originalRequestedOrientation
        }
        val state = playbackStateHolder.value
        if (state != null) {
            if (isChangingConfigurations) {
                PictureInPicturePlaybackHandoff.retainAcrossConfigChange(state)
            } else if (!pipEntryConfirmedState.value) {
                PictureInPicturePlaybackHandoff.notifyFailed(state)
            } else {
                PictureInPicturePlaybackHandoff.clear(state)
                state.releasePlayback()
            }
        }
        playbackStateHolder.value = null
        super.onDestroy()
    }

    private data class PipParamsSnapshot(
        val isPlaying: Boolean,
        val isAudioOnly: Boolean,
        val autoEnter: Boolean,
        val videoWidth: Int,
        val videoHeight: Int,
        val videoRotation: Int,
        val seekVersion: Int
    )
}
