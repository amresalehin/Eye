package com.amresalehin.emregallery

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.amresalehin.emregallery.ui.AudioNowPlayingScreen
import com.amresalehin.emregallery.ui.ThumbnailUtils
import com.amresalehin.emregallery.ui.VideoPlayerControlsBar
import com.amresalehin.emregallery.ui.VideoPlayerTopActions
import com.amresalehin.emregallery.ui.VideoPlayerSurface
import com.amresalehin.emregallery.ui.ViewerVideoState
import com.amresalehin.emregallery.ui.theme.EmreGalleryTheme
import androidx.compose.runtime.withFrameNanos

/**
 * Owns only the floating video window. MainActivity remains a normal full-size activity
 * behind it, revealing the previous gallery screen once PiP entry succeeds.
 */
class PlayerPipActivity : FragmentActivity() {
    companion object {
        const val EXTRA_VIDEO_WIDTH = "com.amresalehin.emregallery.extra.PIP_VIDEO_WIDTH"
        const val EXTRA_VIDEO_HEIGHT = "com.amresalehin.emregallery.extra.PIP_VIDEO_HEIGHT"
        const val EXTRA_VIDEO_ROTATION = "com.amresalehin.emregallery.extra.PIP_VIDEO_ROTATION"
    }

    private var playbackState: ViewerVideoState? = null
    private val pipModeState = mutableStateOf(false)
    private var pipEntryAttempted = false
    private var pipEntryConfirmed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        val (numerator, denominator) = if (state.isAudioOnly) {
            16 to 9
        } else {
            safePictureInPictureAspectRatio(width, height, rotationDegrees)
        }
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(numerator, denominator))
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setSeamlessResizeEnabled(true)
                    setAutoEnterEnabled(state.isPlaying)
                }
            }
            .build()
        runCatching { setPictureInPictureParams(params) }
            .onFailure {
                Log.w("PlayerPipActivity", "Unable to set PiP parameters", it)
                PictureInPicturePlaybackHandoff.notifyFailed(state)
                finish()
                return
            }

        setContent {
            val isInPip by pipModeState
            EmreGalleryTheme(theme = "dark", surfaceColor = Color.Black, window = window) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    // Never attach a VLC video surface when the user selected audio-only.
                    // The same player instance and :no-video media option remain active.
                    if (state.isAudioOnly) {
                        AudioNowPlayingScreen(
                            title = state.displayName,
                            subtitle = "Audio-only playback",
                            artworkModel = remember(state.mediaUri) {
                                ThumbnailUtils.buildViewerRequest(
                                    this@PlayerPipActivity,
                                    state.mediaUri,
                                    isVideo = true
                                )
                            },
                            playbackState = state,
                            compact = isInPip,
                            onReturnToVideo = if (!isInPip) {
                                { state.setAudioOnlyMode(false) }
                            } else {
                                null
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        VideoPlayerSurface(
                            videoState = state,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (!isInPip && state.isVideo && !state.isAudioOnly) {
                        VideoPlayerTopActions(
                            videoState = state,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .statusBarsPadding()
                                .padding(top = 12.dp, end = 12.dp)
                        )
                    }
                    if (!isInPip && !state.isAudioOnly) {
                        VideoPlayerControlsBar(
                            videoState = state,
                            onEnterPictureInPicture = null,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                }
            }

            LaunchedEffect(state) {
                // Let Compose attach the already-running VLC surface before shrinking this
                // activity into PiP. Playback itself is never restarted.
                withFrameNanos { }
                withFrameNanos { }
                requestPictureInPicture()
            }
        }
    }

    private fun requestPictureInPicture() {
        if (pipEntryAttempted || isFinishing || isDestroyed || isInPictureInPictureMode) return
        val state = playbackState ?: return
        pipEntryAttempted = true

        runCatching {
            val (numerator, denominator) = if (state.isAudioOnly) {
                16 to 9
            } else {
                safePictureInPictureAspectRatio(
                    intent.getIntExtra(EXTRA_VIDEO_WIDTH, 16),
                    intent.getIntExtra(EXTRA_VIDEO_HEIGHT, 9),
                    intent.getIntExtra(EXTRA_VIDEO_ROTATION, 0)
                )
            }
            val entered = enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(numerator, denominator))
                    .apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            setSeamlessResizeEnabled(true)
                            setAutoEnterEnabled(state.isPlaying)
                        }
                    }
                    .build()
            )
            if (!entered && !isInPictureInPictureMode) {
                PictureInPicturePlaybackHandoff.notifyFailed(state)
                finish()
            }
        }.onFailure {
            Log.w("PlayerPipActivity", "Unable to enter PiP mode", it)
            PictureInPicturePlaybackHandoff.notifyFailed(state)
            finish()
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
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            !isInPictureInPictureMode &&
            playbackState?.isPlaying == true
        ) {
            pipEntryAttempted = false
            requestPictureInPicture()
        }
    }

    override fun onDestroy() {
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
