package com.amresalehin.emregallery

import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.util.Log
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.amresalehin.emregallery.ui.VideoPlayerControlsBar
import com.amresalehin.emregallery.ui.VideoPlayerSurface
import com.amresalehin.emregallery.ui.ViewerVideoState
import com.amresalehin.emregallery.ui.mediaPrefersPortraitOrientation
import com.amresalehin.emregallery.ui.theme.EmreGalleryTheme
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.withFrameNanos

/**
 * Owns the persistent player surface in both PiP and expanded Player Mode.
 * MainActivity remains a normal gallery activity behind this dedicated player activity.
 */
class PlayerPipActivity : FragmentActivity() {
    companion object {
        const val EXTRA_VIDEO_WIDTH = "com.amresalehin.emregallery.extra.PIP_VIDEO_WIDTH"
        const val EXTRA_VIDEO_HEIGHT = "com.amresalehin.emregallery.extra.PIP_VIDEO_HEIGHT"
        const val EXTRA_VIDEO_ROTATION = "com.amresalehin.emregallery.extra.PIP_VIDEO_ROTATION"
    }

    private var playbackState: ViewerVideoState? = null
    private val pipModeState = mutableStateOf(false)
    private val portraitOverrideState = mutableStateOf<Boolean?>(null)
    private var pipEntryAttempted = false
    private var pipEntryConfirmed = false
    private var originalRequestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var videoPrefersPortrait = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        originalRequestedOrientation = requestedOrientation
        playbackState = PictureInPicturePlaybackHandoff.stateForPlayerActivity()
        val state = playbackState
        if (state == null) {
            finish()
            return
        }

        window.setBackgroundDrawableResource(android.R.color.black)
        val width = intent.getIntExtra(EXTRA_VIDEO_WIDTH, 16)
        val height = intent.getIntExtra(EXTRA_VIDEO_HEIGHT, 9)
        val rotationDegrees = intent.getIntExtra(EXTRA_VIDEO_ROTATION, 0)
        videoPrefersPortrait = mediaPrefersPortraitOrientation(width, height, rotationDegrees)

        updatePictureInPictureParams()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val currentState = playbackState
                if (currentState?.isFullscreen == true && !isInPictureInPictureMode) {
                    currentState.isFullscreen = false
                    portraitOverrideState.value = null
                } else {
                    finish()
                }
            }
        })

        setContent {
            val isInPip by pipModeState
            val portraitOverride by portraitOverrideState
            EmreGalleryTheme(theme = "dark", surfaceColor = Color.Black, window = window) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    VideoPlayerSurface(
                        videoState = state,
                        modifier = Modifier.fillMaxSize()
                    )

                    if (!isInPip) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            IconButton(onClick = { finish() }) {
                                Icon(
                                    imageVector = Icons.Default.ArrowBack,
                                    contentDescription = "Close player",
                                    tint = Color.White
                                )
                            }

                            if (state.isFullscreen) {
                                IconButton(
                                    onClick = {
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

            // Keep Android 12+ automatic PiP eligibility synchronized with live VLC state.
            // This matters after the user expands PiP, pauses/resumes, or starts a new frame.
            LaunchedEffect(state) {
                snapshotFlow {
                    shouldAutomaticallyEnterPictureInPicture(state)
                }.distinctUntilChanged().collect {
                    updatePictureInPictureParams()
                }
            }

            // Restore immersive orientation/system bars when the PiP window expands back to Player Mode.
            LaunchedEffect(isInPip, state.isFullscreen, portraitOverride) {
                if (isInPip) return@LaunchedEffect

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
                // Give Compose two frames to attach the same, already-running VLC player surface.
                withFrameNanos { }
                withFrameNanos { }
                requestPictureInPicture()
            }
        }

    }

    private fun supportsPictureInPicture(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun canManuallyEnterPictureInPicture(state: ViewerVideoState): Boolean =
        supportsPictureInPicture() &&
            state.isVideo &&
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
                manualTranscodeInProgress = state.manualTranscodeInProgress
            )

    private fun buildPictureInPictureParams(state: ViewerVideoState): PictureInPictureParams {
        val (numerator, denominator) = safePictureInPictureAspectRatio(
            intent.getIntExtra(EXTRA_VIDEO_WIDTH, 16),
            intent.getIntExtra(EXTRA_VIDEO_HEIGHT, 9),
            intent.getIntExtra(EXTRA_VIDEO_ROTATION, 0)
        )
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational(numerator, denominator))
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setSeamlessResizeEnabled(true)
                    setAutoEnterEnabled(!isInPictureInPictureMode && shouldAutomaticallyEnterPictureInPicture(state))
                }
            }
            .build()
    }

    private fun updatePictureInPictureParams() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val state = playbackState ?: return
        runCatching {
            setPictureInPictureParams(buildPictureInPictureParams(state))
        }.onFailure {
            Log.w("PlayerPipActivity", "Unable to update PiP parameters", it)
        }
    }

    private fun requestPictureInPicture() {
        if (pipEntryAttempted || isFinishing || isDestroyed || isInPictureInPictureMode) return
        val state = playbackState ?: return
        if (!canManuallyEnterPictureInPicture(state)) return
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
        if (!pipEntryConfirmed) {
            // Initial handoff failed: let the original ViewerScreen reclaim its VLC surface.
            PictureInPicturePlaybackHandoff.notifyFailed(state)
            finish()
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
        if (isInPictureInPictureMode && !pipEntryConfirmed) {
            pipEntryConfirmed = true
            playbackState?.let(PictureInPicturePlaybackHandoff::notifyEntered)
        } else if (!isInPictureInPictureMode) {
            // Allow the in-app PiP control and legacy Home callback to enter PiP again.
            pipEntryAttempted = false
        }
        updatePictureInPictureParams()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            !isInPictureInPictureMode &&
            playbackState?.let(::shouldAutomaticallyEnterPictureInPicture) == true
        ) {
            pipEntryAttempted = false
            requestPictureInPicture()
        }
    }

    override fun onDestroy() {
        runCatching {
            WindowCompat.getInsetsController(window, window.decorView)
                .show(WindowInsetsCompat.Type.systemBars())
            requestedOrientation = originalRequestedOrientation
        }
        val state = playbackState
        if (state != null) {
            if (!pipEntryConfirmed) {
                PictureInPicturePlaybackHandoff.notifyFailed(state)
            } else {
                PictureInPicturePlaybackHandoff.clear(state)
                state.releaseLibVlc()
            }
        }
        playbackState = null
        super.onDestroy()
    }
}
