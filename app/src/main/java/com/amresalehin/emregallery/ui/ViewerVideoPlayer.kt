@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.amresalehin.emregallery.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem as Media3MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException as Media3PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.amresalehin.emregallery.data.OkHttpDownloader
import com.amresalehin.emregallery.shouldPausePlaybackForLifecycle
import org.videolan.libvlc.Media as VlcMedia
import org.videolan.libvlc.interfaces.IMedia as VlcIMedia
import org.videolan.libvlc.MediaPlayer as VlcMediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.io.File

/**
 * State holder for video playback in the media viewer.
 * Respects session-wide playback intent so manually paused videos don't autoplay when swiping.
 */
private fun isLocalMediaUri(uri: String): Boolean {
    if (uri.isBlank()) return false
    val scheme = uri.substringBefore(':', missingDelimiterValue = "")
        .trim()
        .lowercase()
    return scheme.isBlank() || scheme in setOf("content", "file", "android.resource")
}

enum class PlaybackEngine { MEDIA3, LIBVLC }

enum class PlaybackDecoderPreference { AUTOMATIC, HARDWARE, SOFTWARE }

enum class PlaybackTrackType { AUDIO, SUBTITLE }

data class PlaybackTrackOption(
    val key: String,
    val label: String,
    val selected: Boolean,
    val vlcTrackId: Int? = null,
    val mediaTrackGroup: androidx.media3.common.TrackGroup? = null,
    val mediaTrackIndex: Int = -1,
    val isOff: Boolean = false
)

/**
 * Tracks the extra taps that follow YouTube-style double-tap seeking.
 * The first double-tap is 10 seconds; each rapid same-side tap adds 10 seconds.
 */
internal class VideoSeekTapSequence(
    private val continuationWindowMs: Long = 650L,
    private val stepMs: Long = 10_000L
) {
    var direction: Int = 0
        private set
    var cumulativeSeekMs: Long = 0L
        private set
    private var lastTapAtMs: Long = 0L

    fun start(direction: Int, timestampMs: Long): Long {
        require(direction == -1 || direction == 1) { "Seek direction must be -1 or 1" }
        this.direction = direction
        cumulativeSeekMs = stepMs
        lastTapAtMs = timestampMs
        return cumulativeSeekMs
    }

    fun addTap(direction: Int, timestampMs: Long): Long? {
        val isContinuation = direction == this.direction &&
            this.direction != 0 &&
            timestampMs >= lastTapAtMs &&
            timestampMs - lastTapAtMs <= continuationWindowMs
        if (!isContinuation) {
            reset()
            return null
        }

        cumulativeSeekMs += stepMs
        lastTapAtMs = timestampMs
        return cumulativeSeekMs
    }

    fun reset() {
        direction = 0
        cumulativeSeekMs = 0L
        lastTapAtMs = 0L
    }
}

/** Computes the visible seek total for a direct tap on the active gesture overlay. */
internal fun nextSeekFeedbackAmountMs(
    currentFeedback: String?,
    currentAmountMs: Long,
    isForward: Boolean
): Long {
    val requestedFeedback = if (isForward) "+10s" else "−10s"
    return if (currentFeedback == requestedFeedback) {
        (currentAmountMs + 10_000L).coerceAtLeast(10_000L)
    } else {
        10_000L
    }
}

/**
 * Shared playback state for Media3-first playback and the LibVLC compatibility fallback.
 */
@Stable
class ViewerVideoState(
    val isVideo: Boolean,
    val isAudio: Boolean = false,
    initialPlayIntent: Boolean,
    onPlayIntentChange: (Boolean) -> Unit,
    private val appContext: Context? = null,
    private val mediaUri: String = "",
    initialDurationMs: Long = 0L,
    val player: ExoPlayer? = null,
    initialEngine: PlaybackEngine = if (player != null) PlaybackEngine.MEDIA3 else PlaybackEngine.LIBVLC
) {
    var isFirstFrameRendered by mutableStateOf(false)
    var isPlaying by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(initialDurationMs.coerceAtLeast(0L))
    var isMuted by mutableStateOf(false)
    var isFullscreen by mutableStateOf(false)
    var isAudioOnly by mutableStateOf(false)
        private set
    var isOutputModeTransitioning by mutableStateOf(false)
        private set
    var isSpeedBoostActive by mutableStateOf(false)
    var isUserScrubbing by mutableStateOf(false)
    var seekFeedback by mutableStateOf<String?>(null)
        private set
    var seekFeedbackAmountMs by mutableLongStateOf(10_000L)
        private set
    var seekFeedbackVersion by mutableIntStateOf(0)
        private set
    var isPreparing by mutableStateOf(true)
        private set
    var activeEngine by mutableStateOf(initialEngine)
        private set
    var decoderPreference by mutableStateOf(PlaybackDecoderPreference.AUTOMATIC)
        private set
    var playbackError by mutableStateOf<String?>(null)
        private set
    var isHighResolutionPlaybackBlocked by mutableStateOf(false)
        private set
    var manualTranscodeInProgress by mutableStateOf(false)
        private set
    var manualTranscodeMessage by mutableStateOf<String?>(null)
        private set
    var libVlcPlayer: VlcMediaPlayer? by mutableStateOf(null)
        private set
    var audioTrackOptions by mutableStateOf<List<PlaybackTrackOption>>(emptyList())
        private set
    var subtitleTrackOptions by mutableStateOf<List<PlaybackTrackOption>>(emptyList())
        private set

    private var localAssetDescriptor: AssetFileDescriptor? = null
    private var libVlcViewsAttached = false
    private var libVlcViewsOwner: Any? = null
    var videoWidth by mutableIntStateOf(0)
        private set
    var videoHeight by mutableIntStateOf(0)
        private set
    var videoRotationDegrees by mutableIntStateOf(0)
        private set
    private var audioFocusRequest: AudioFocusRequest? = null
    private var isAudioDucked = false
    @Volatile private var playbackEnded = false
    private var softwareFallbackAttempted = false
    private var alternateDemuxAttempted = false
    private var forceAvFormatDemux = false
    private var audioOnlyFallbackAttempted = false
    @Volatile private var forceAudioOnlyOutput = false
    private var localCompatibilityChecked = false
    private var localHardwareVideoDecoderSupported: Boolean? = null
    @Volatile private var forceMediaRecreation = false
    @Volatile private var localHighResolutionVideo = false
    @Volatile private var forceHighResolutionPlayback = false
    private var localVideoFormat: LocalVideoFormat? = null
    private var localVideoTranscoder: LocalVideoTranscoder? = null
    @Volatile private var playIntent = initialPlayIntent
    @Volatile private var onPlayIntentChangeCallback: ((Boolean) -> Unit)? = onPlayIntentChange
    private var fallbackStartPositionMs = 0L
    private var fallbackAttempted = false
    private var media3Released = false

    val isUsingLibVlc: Boolean
        get() = activeEngine == PlaybackEngine.LIBVLC

    private val media3Listener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            if (activeEngine == PlaybackEngine.MEDIA3 && !playbackReleased) {
                isFirstFrameRendered = true
                isPreparing = false
                isOutputModeTransitioning = false
                playbackError = null
            }
        }

        override fun onIsPlayingChanged(playing: Boolean) {
            if (activeEngine != PlaybackEngine.MEDIA3 || playbackReleased) return
            isPlaying = playing
            if (playing) {
                requestAudioFocus()
            } else if (player?.playWhenReady != true) {
                // Keep focus during a temporary rebuffer. User pause/focus loss clears
                // playWhenReady and follows the normal abandon path.
                abandonAudioFocus()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (activeEngine != PlaybackEngine.MEDIA3 || playbackReleased) return
            when (playbackState) {
                Player.STATE_BUFFERING -> isPreparing = true
                Player.STATE_READY -> {
                    durationMs = player?.duration?.takeIf { it > 0L } ?: durationMs
                    isPreparing = false
                    isOutputModeTransitioning = false
                    playbackError = null
                    if (!isVideo) isFirstFrameRendered = true
                    refreshTrackOptions()
                }
                Player.STATE_ENDED -> {
                    isPlaying = false
                    abandonAudioFocus()
                }
            }
        }

        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            if (activeEngine == PlaybackEngine.MEDIA3 && !playbackReleased) {
                refreshTrackOptions()
            }
        }

        override fun onPlayerError(error: Media3PlaybackException) {
            if (activeEngine == PlaybackEngine.MEDIA3 && !playbackReleased) {
                tryStartLibVlcFallback(error)
            }
        }
    }

    init {
        player?.addListener(media3Listener)
    }

    // All potentially blocking LibVLC calls run on one serialized native worker.
    // Android surface attach/detach and Compose state publication stay on the main thread.
    // Keep Android Looper access lazy: pure JVM state tests construct this
    // holder without a mocked Android main looper.
    private val mainHandler by lazy(LazyThreadSafetyMode.NONE) {
        Handler(Looper.getMainLooper())
    }
    private val playbackHandlerLock = Any()
    @Volatile private var playbackThread: HandlerThread? = null
    @Volatile private var playbackWorker: Handler? = null
    @Volatile private var playbackReleased = false
    @Volatile private var playerGeneration = 0L
    @Volatile private var initializationInFlight = false

    private fun nativeHandler(): Handler = synchronized(playbackHandlerLock) {
        playbackWorker ?: HandlerThread("Eye-LibVLC").apply {
            start()
            playbackThread = this
        }.let { thread ->
            Handler(thread.looper).also { playbackWorker = it }
        }
    }

    private fun postPlayback(action: () -> Unit) {
        if (playbackReleased) return
        nativeHandler().post {
            if (!playbackReleased) action()
        }
    }

    private fun postToMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
        } else {
            mainHandler.post(action)
        }
    }

    private fun releaseNativeResources(
        player: VlcMediaPlayer?,
        descriptor: AssetFileDescriptor?
    ) {
        // The shared LibVLC core remains alive for the next video.
        runCatching { player?.stop() }
        runCatching { player?.release() }
        runCatching { descriptor?.close() }
    }

    val isPlayableMedia: Boolean
        get() = isVideo || isAudio

    val isPlayable: Boolean
        get() = playbackError == null && if (isUsingLibVlc) libVlcPlayer != null else player != null

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        mainHandler.post {
            if (playbackReleased) return@post
            when (focusChange) {
                AudioManager.AUDIOFOCUS_LOSS,
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    if (isPlaying) pauseForLifecycle() else abandonAudioFocus()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                    isAudioDucked = true
                    if (!isMuted) {
                        if (!isUsingLibVlc) {
                            runCatching { player?.volume = 0.25f }
                        } else {
                            val vlc = libVlcPlayer
                            if (vlc != null) {
                                postPlayback {
                                    if (vlc === libVlcPlayer) runCatching { vlc.setVolume(25) }
                                }
                            }
                        }
                    }
                }
                AudioManager.AUDIOFOCUS_GAIN -> {
                    if (isAudioDucked) {
                        isAudioDucked = false
                        if (!isMuted) {
                            if (!isUsingLibVlc) {
                                runCatching { player?.volume = 1f }
                            } else {
                                val vlc = libVlcPlayer
                                if (vlc != null) {
                                    postPlayback {
                                        if (vlc === libVlcPlayer) runCatching { vlc.setVolume(100) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun requestAudioFocus() {
        val manager = appContext?.applicationContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return
        val existing = audioFocusRequest
        val request = existing ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )
            .setOnAudioFocusChangeListener(audioFocusChangeListener)
            .build()
            .also { audioFocusRequest = it }
        runCatching { manager.requestAudioFocus(request) }
    }

    private fun abandonAudioFocus() {
        val restoreVolume = isAudioDucked && !isMuted
        isAudioDucked = false
        if (restoreVolume) {
            if (!isUsingLibVlc) {
                runCatching { player?.volume = 1f }
            } else {
                val vlc = libVlcPlayer
                if (vlc != null) {
                    postPlayback {
                        if (vlc === libVlcPlayer) runCatching { vlc.setVolume(100) }
                    }
                }
            }
        }

        val request = audioFocusRequest ?: return
        val manager = appContext?.applicationContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return
        runCatching { manager.abandonAudioFocusRequest(request) }
    }

    fun nudgePausedSurfaceFrame() {
        if (isPlaying || playbackReleased) return
        if (!isUsingLibVlc) {
            val exo = player ?: return
            runCatching { exo.seekTo(exo.currentPosition.coerceAtLeast(0L)) }
            return
        }
        val vlc = libVlcPlayer ?: return
        val target = currentPositionMs()
        postPlayback {
            if (vlc === libVlcPlayer && !isPlaying) {
                runCatching { vlc.setTime(target) }
            }
        }
    }

    private fun refreshDecodedVideoDimensions(player: VlcMediaPlayer, generation: Long) {
        postPlayback {
            if (player !== libVlcPlayer || generation != playerGeneration) return@postPlayback
            val track = runCatching { player.currentVideoTrack }.getOrNull() ?: return@postPlayback
            val w = track.width
            val h = track.height
            if (w <= 0 || h <= 0) return@postPlayback
            val rotation = when (track.orientation) {
                VlcIMedia.VideoTrack.Orientation.RightTop,
                VlcIMedia.VideoTrack.Orientation.LeftTop -> 90
                VlcIMedia.VideoTrack.Orientation.BottomRight,
                VlcIMedia.VideoTrack.Orientation.BottomLeft -> 180
                VlcIMedia.VideoTrack.Orientation.LeftBottom,
                VlcIMedia.VideoTrack.Orientation.RightBottom -> 270
                else -> 0
            }
            mainHandler.post {
                if (!playbackReleased && player === libVlcPlayer && generation == playerGeneration) {
                    videoWidth = w
                    videoHeight = h
                    videoRotationDegrees = rotation
                }
            }
        }
    }

    fun togglePlayPause() {
        val targetPlay = !isPlaying
        playIntent = targetPlay
        isPlaying = targetPlay
        onPlayIntentChangeCallback?.invoke(targetPlay)
        if (targetPlay) requestAudioFocus() else abandonAudioFocus()

        if (!isUsingLibVlc) {
            runCatching {
                if (targetPlay) player?.play() else player?.pause()
            }.onFailure {
                isPlaying = false
                playbackError = "Media3 could not change playback state."
            }
            return
        }

        val vlc = libVlcPlayer
        val shouldRestartFromEnd = targetPlay && playbackEnded
        if (shouldRestartFromEnd) {
            playbackEnded = false
            positionMs = fallbackStartPositionMs
        }
        if (vlc != null) {
            postPlayback {
                if (vlc === libVlcPlayer) {
                    runCatching {
                        if (shouldRestartFromEnd) {
                            vlc.stop()
                            vlc.play()
                        } else if (targetPlay) {
                            vlc.play()
                        } else {
                            vlc.pause()
                        }
                    }
                }
            }
        }
    }

    fun pauseForLifecycle() {
        abandonAudioFocus()
        isPlaying = false
        if (!isUsingLibVlc) {
            runCatching { player?.pause() }
            return
        }
        val vlc = libVlcPlayer
        if (vlc != null) {
            postPlayback {
                if (vlc === libVlcPlayer) runCatching { vlc.pause() }
            }
        }
    }

    fun seekTo(position: Long) {
        val safePosition = position.coerceAtLeast(0L)
        positionMs = safePosition
        if (!isUsingLibVlc) {
            runCatching { player?.seekTo(safePosition) }
                .onFailure { playbackError = "Media3 could not seek in this item." }
            return
        }

        val vlc = libVlcPlayer
        if (playbackEnded) {
            // LibVLC ignores setTime() once in libvlc_Ended state until stop() + play() runs.
            fallbackStartPositionMs = safePosition
            if (isPlaying && vlc != null) {
                playbackEnded = false
                postPlayback {
                    if (vlc === libVlcPlayer) {
                        runCatching {
                            vlc.stop()
                            vlc.play()
                        }
                    }
                }
            }
            return
        }
        if (vlc != null) {
            postPlayback {
                if (vlc === libVlcPlayer) runCatching { vlc.setTime(safePosition) }
            }
        }
    }

    fun seekBy(deltaMs: Long, feedbackAmountMs: Long = kotlin.math.abs(deltaMs)) {
        if (!isPlayable) return
        val current = currentPositionMs()
        val maxPosition = currentDurationMs().takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = if (deltaMs < 0L) {
            (current + deltaMs).coerceAtLeast(0L)
        } else {
            (current + deltaMs).coerceAtMost(maxPosition)
        }
        seekTo(target)
        seekFeedback = if (deltaMs < 0L) "−10s" else "+10s"
        seekFeedbackAmountMs = feedbackAmountMs.coerceAtLeast(10_000L)
        // Increment for every seek, including successive taps in one seek burst.
        seekFeedbackVersion++
    }

    fun clearSeekFeedback(expectedVersion: Int, expectedFeedback: String) {
        if (seekFeedbackVersion == expectedVersion && seekFeedback == expectedFeedback) {
            seekFeedback = null
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val safeSpeed = speed.coerceIn(0.25f, 3f)
        if (!isUsingLibVlc) {
            runCatching { player?.setPlaybackParameters(PlaybackParameters(safeSpeed)) }
                .onFailure { playbackError = "Media3 could not change playback speed." }
        } else {
            val vlc = libVlcPlayer
            if (vlc != null) {
                postPlayback {
                    if (vlc === libVlcPlayer) runCatching { vlc.setRate(safeSpeed) }
                }
            }
        }
        isSpeedBoostActive = safeSpeed > 1.01f
    }

    fun toggleMute() {
        val newMuted = !isMuted
        isMuted = newMuted
        if (!isUsingLibVlc) {
            runCatching {
                player?.volume = when {
                    newMuted -> 0f
                    isAudioDucked -> 0.25f
                    else -> 1f
                }
            }
            return
        }
        val vlc = libVlcPlayer
        if (vlc != null) {
            val targetVolume = when {
                newMuted -> 0
                isAudioDucked -> 25
                else -> 100
            }
            postPlayback {
                if (vlc === libVlcPlayer) {
                    runCatching { vlc.setVolume(targetVolume) }
                }
            }
        }
    }

    fun currentPositionMs(): Long =
        if (isUsingLibVlc) positionMs.coerceAtLeast(0L)
        else player?.currentPosition?.coerceAtLeast(0L) ?: positionMs.coerceAtLeast(0L)

    fun currentDurationMs(): Long =
        if (isUsingLibVlc) durationMs.coerceAtLeast(0L)
        else player?.duration?.takeIf { it > 0L } ?: durationMs.coerceAtLeast(0L)

    fun refreshProgress() {
        if (isUsingLibVlc) return
        val exo = player ?: return
        positionMs = exo.currentPosition.coerceAtLeast(0L)
        durationMs = exo.duration.takeIf { it > 0L } ?: durationMs
        isPlaying = exo.isPlaying
    }

    private fun startMedia3Playback(): Boolean {
        if (playbackReleased) return false
        val exo = player
        if (exo == null) {
            isPreparing = false
            playbackError = "Media3 is unavailable for this item."
            activeEngine = PlaybackEngine.LIBVLC
            return startLibVlcPlayback()
        }

        activeEngine = PlaybackEngine.MEDIA3
        isPreparing = true
        playbackError = null
        val targetPosition = positionMs.coerceAtLeast(0L)
        return runCatching {
            if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
            if (targetPosition > 0L) exo.seekTo(targetPosition)
            exo.volume = when {
                isMuted -> 0f
                isAudioDucked -> 0.25f
                else -> 1f
            }
            exo.playWhenReady = playIntent
            if (playIntent) exo.play() else exo.pause()
            true
        }.getOrElse {
            positionMs = exo.currentPosition.coerceAtLeast(0L)
            playIntent = exo.playWhenReady
            runCatching {
                exo.pause()
                exo.stop()
            }
            activeEngine = PlaybackEngine.LIBVLC
            isFirstFrameRendered = false
            isPreparing = true
            playbackError = "Media3 could not start this item. Trying LibVLC…"
            startLibVlcPlayback()
        }
    }

    fun markMedia3Ready() {
        isPreparing = false
        isOutputModeTransitioning = false
        playbackError = null
        if (!isVideo) isFirstFrameRendered = true
    }

    fun tryStartLibVlcFallback(error: Media3PlaybackException): Boolean {
        val canFallback = activeEngine == PlaybackEngine.MEDIA3 &&
            !fallbackAttempted &&
            PlaybackSourceResolver.shouldAttemptLibVlcFallback(error.errorCode, mediaUri)
        if (!canFallback) {
            isPlaying = false
            abandonAudioFocus()
            isPreparing = false
            playbackError = "Media3 could not play this item (error ${error.errorCode})."
            return false
        }

        fallbackAttempted = true
        positionMs = player?.currentPosition?.coerceAtLeast(0L) ?: positionMs
        playIntent = player?.playWhenReady ?: playIntent
        runCatching {
            player?.pause()
            player?.stop()
        }
        activeEngine = PlaybackEngine.LIBVLC
        isFirstFrameRendered = false
        isPreparing = true
        playbackError = "Media3 could not decode this item. Trying LibVLC…"
        return startLibVlcPlayback()
    }

    /**
     * Initializes LibVLC for protocols without a Media3 source module or as the
     * guarded parser/demuxer/decoder fallback. Cookie values are read from the same
     * session cookie jar used by Eye's browser and downloader.
     */
    private fun startLibVlcPlayback(): Boolean {
        if (playbackReleased) return false

        if (activeEngine != PlaybackEngine.LIBVLC) {
            positionMs = player?.currentPosition?.coerceAtLeast(0L) ?: positionMs
            runCatching { player?.pause() }
            activeEngine = PlaybackEngine.LIBVLC
            isFirstFrameRendered = false
        }

        val context = appContext?.applicationContext
        if (context == null) {
            isPreparing = false
            playbackError = "LibVLC is unavailable on this device."
            return false
        }

        val existingPlayer = libVlcPlayer
        if (existingPlayer != null && playbackError == null && !forceMediaRecreation) {
            val targetPosition = positionMs.coerceAtLeast(0L)
            isPreparing = true
            postPlayback {
                if (existingPlayer !== libVlcPlayer) return@postPlayback
                runCatching {
                    existingPlayer.setTime(targetPosition)
                    existingPlayer.setVolume(if (isMuted) 0 else 100)
                    if (!isVideo) {
                        if (playIntent) existingPlayer.play() else existingPlayer.pause()
                    }
                }.onSuccess {
                    mainHandler.post {
                        if (!playbackReleased && existingPlayer === libVlcPlayer) {
                            playbackError = null
                            isPreparing = false
                            positionMs = targetPosition
                            refreshTrackOptions()
                        }
                    }
                }.onFailure {
                    mainHandler.post {
                        if (!playbackReleased && existingPlayer === libVlcPlayer) {
                            isPreparing = false
                            playbackError = "LibVLC could not resume this item."
                        }
                    }
                }
            }
            return true
        }

        // Do not queue duplicate initializations while the first native setup is pending.
        if (initializationInFlight && existingPlayer == null) return true

        // Surface APIs must be detached on the UI thread before the old native player is released.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            detachLibVlcViews()
        } else {
            mainHandler.post { detachLibVlcViews() }
        }

        isPreparing = true
        initializationInFlight = true
        val requestGeneration = ++playerGeneration
        nativeHandler().post {
            if (playbackReleased || requestGeneration != playerGeneration) {
                if (requestGeneration == playerGeneration) {
                    initializationInFlight = false
                }
                return@post
            }
            startLibVlcPlaybackOnNativeThread(requestGeneration)
        }
        return true
    }

    private fun startLibVlcPlaybackOnNativeThread(requestGeneration: Long): Boolean {
        val context = appContext?.applicationContext
        if (context == null) {
            if (requestGeneration == playerGeneration) initializationInFlight = false
            postToMain {
                if (!playbackReleased && requestGeneration == playerGeneration) {
                    isPreparing = false
                    playbackError = "LibVLC is unavailable on this device."
                }
            }
            return false
        }

        // Inspect local 4K/8K files off the UI thread before creating a VLC player.
        // If the device has no hardware decoder for the actual codec, resolution and frame rate,
        // show an explicit error instead of starting an expensive full-resolution software decode.
        if (isVideo && isLocalMediaUri(mediaUri) && !localCompatibilityChecked) {
            localCompatibilityChecked = true
            val compatibility = LocalVideoCompatibilityProbe.inspect(context, mediaUri)
            localVideoFormat = compatibility.videoFormat
            localHighResolutionVideo = compatibility.isHighResolution
            localHardwareVideoDecoderSupported = compatibility.hasCompatibleHardwareDecoder
        }

        if (shouldBlockHighResolutionVideo(
                isVideo = isVideo,
                isLocalMedia = isLocalMediaUri(mediaUri),
                isHighResolution = localHighResolutionVideo,
                hasCompatibleHardwareDecoder = localHardwareVideoDecoderSupported,
                isAudioOnly = isAudioOnly,
                forcePlay = forceHighResolutionPlayback
            )
        ) {
            initializationInFlight = false
            postToMain {
                if (!playbackReleased && requestGeneration == playerGeneration) {
                    if (!startAudioOnlyFallback()) {
                        isPlaying = false
                        isFirstFrameRendered = false
                        isPreparing = false
                        isOutputModeTransitioning = false
                        isHighResolutionPlaybackBlocked = true
                        playbackError = "This device cannot hardware-decode this high-resolution video."
                    }
                }
            }
            return false
        }

        val targetPosition = currentPositionMs()

        // Reuse the current player when retrying does not require a decoder reset.
        val existingPlayer = libVlcPlayer
        if (existingPlayer != null && playbackError == null && !forceMediaRecreation) {
            var resumeError: Throwable? = null
            runCatching {
                existingPlayer.setTime(targetPosition)
                existingPlayer.setVolume(if (isMuted) 0 else 100)
                if (!isVideo) {
                    if (playIntent) existingPlayer.play() else existingPlayer.pause()
                }
            }.onFailure { resumeError = it }
            if (requestGeneration == playerGeneration) initializationInFlight = false
            if (resumeError != null) {
                postToMain {
                    if (!playbackReleased && existingPlayer === libVlcPlayer && requestGeneration == playerGeneration) {
                        isPreparing = false
                        playbackError = "LibVLC could not resume this item."
                    }
                }
                return false
            }
            postToMain {
                if (!playbackReleased && existingPlayer === libVlcPlayer && requestGeneration == playerGeneration) {
                    playbackError = null
                    isPreparing = false
                    positionMs = targetPosition
                    refreshTrackOptions()
                }
            }
            return true
        }

        // Release an existing player before rebuilding it so retries never stack native instances.
        if (existingPlayer != null) releaseLibVlcBlocking()
        forceMediaRecreation = false

        var descriptor: AssetFileDescriptor? = null
        var fallbackPlayer: VlcMediaPlayer? = null

        return try {
            fallbackStartPositionMs = targetPosition
            // Reuse the engine warmed during application startup. Only the per-video
            // MediaPlayer and Media are created when a user opens a file.
            val vlcInstance = SharedLibVlcEngine.get(context)
            val vlcPlayer = VlcMediaPlayer(vlcInstance)
            fallbackPlayer = vlcPlayer

            vlcPlayer.setEventListener { event ->
                val update = Runnable {
                    if (playbackReleased ||
                        requestGeneration != playerGeneration ||
                        libVlcPlayer !== vlcPlayer
                    ) return@Runnable

                    when (event.type) {
                        VlcMediaPlayer.Event.Playing -> {
                            isPreparing = false
                            playbackEnded = false
                            playbackError = null
                            isPlaying = true
                            if (playIntent) requestAudioFocus()
                            if (fallbackStartPositionMs > 0L) {
                                val resumeAt = fallbackStartPositionMs
                                fallbackStartPositionMs = 0L
                                postPlayback {
                                    if (vlcPlayer === libVlcPlayer) {
                                        runCatching { vlcPlayer.setTime(resumeAt) }
                                    }
                                }
                            }
                            if (!playIntent) {
                                postPlayback {
                                    if (vlcPlayer === libVlcPlayer) {
                                        runCatching { vlcPlayer.pause() }
                                    }
                                }
                            }
                            if (!isVideo || isAudioOnly) isFirstFrameRendered = true
                            if (isVideo && isAudioOnly) {
                                // Audio-only is an output choice, not a new media item.
                                // Disable the active video track on this same LibVLC session.
                                postPlayback {
                                    if (vlcPlayer === libVlcPlayer) {
                                        runCatching { vlcPlayer.setVideoTrack(-1) }
                                    }
                                }
                            }
                            refreshTrackOptions()
                        }
                        VlcMediaPlayer.Event.Paused,
                        VlcMediaPlayer.Event.Stopped -> {
                            isPlaying = false
                            abandonAudioFocus()
                        }
                        VlcMediaPlayer.Event.EndReached -> {
                            isPlaying = false
                            playbackEnded = true
                            abandonAudioFocus()
                        }
                        VlcMediaPlayer.Event.TimeChanged ->
                            if (!isUserScrubbing) {
                                positionMs = event.timeChanged.coerceAtLeast(0L)
                            }
                        VlcMediaPlayer.Event.LengthChanged -> {
                            val length = event.lengthChanged
                            if (length > 0L) {
                                durationMs = length
                            }
                        }
                        VlcMediaPlayer.Event.Vout ->
                            if (event.voutCount > 0) {
                                isPreparing = false
                                isFirstFrameRendered = true
                                refreshDecodedVideoDimensions(vlcPlayer, requestGeneration)
                            }
                        VlcMediaPlayer.Event.ESAdded,
                        VlcMediaPlayer.Event.ESDeleted,
                        VlcMediaPlayer.Event.ESSelected -> refreshTrackOptions()
                        VlcMediaPlayer.Event.EncounteredError -> {
                            isPlaying = false
                            abandonAudioFocus()
                            if (localHighResolutionVideo && !isAudioOnly) {
                                if (!startAudioOnlyFallback()) {
                                    isPreparing = false
                                    isFirstFrameRendered = false
                                    isHighResolutionPlaybackBlocked = true
                                    playbackError = if (forceHighResolutionPlayback) {
                                        "Force play failed. This device may not have enough processing power or a compatible software decoder for this video."
                                    } else {
                                        "This device could not decode this high-resolution video."
                                    }
                                }
                            } else if (!recoverLibVlcPlayback() && !startAudioOnlyFallback()) {
                                isPreparing = false
                                isFirstFrameRendered = false
                                playbackError = "LibVLC could not decode this file, even after compatibility retries."
                            }
                        }
                    }
                }
                if (Looper.myLooper() == Looper.getMainLooper()) update.run()
                else mainHandler.post(update)
            }

            val parsedUri = Uri.parse(mediaUri)
            val media = if (parsedUri.scheme.equals("content", ignoreCase = true)) {
                val openedDescriptor = context.contentResolver.openAssetFileDescriptor(parsedUri, "r")
                    ?: throw IllegalStateException("The local media descriptor could not be opened")
                descriptor = openedDescriptor
                VlcMedia(vlcInstance, openedDescriptor)
            } else {
                val sourceUri = if (parsedUri.scheme.isNullOrBlank()) {
                    Uri.fromFile(File(mediaUri))
                } else {
                    parsedUri
                }
                VlcMedia(vlcInstance, sourceUri)
            }

            try {
                // Let LibVLC select a supported hardware decoder in Automatic mode.
                // Software mode explicitly enables the full software codec path.
                when (decoderPreference) {
                    PlaybackDecoderPreference.AUTOMATIC ->
                        media.setHWDecoderEnabled(true, false)
                    PlaybackDecoderPreference.HARDWARE ->
                        media.setHWDecoderEnabled(true, true)
                    PlaybackDecoderPreference.SOFTWARE ->
                        media.setHWDecoderEnabled(false, false)
                }
                // Ask the codec module to output damaged-but-decodable frames rather
                // than dropping every frame marked corrupt by the elementary stream.
                media.addOption(":avcodec-corrupted=true")
                if (isLocalMediaUri(mediaUri)) {
                    // Avoid the previous 1-second buffer target for ordinary local files.
                    media.addOption(":file-caching=${SharedLibVlcEngine.LOCAL_FILE_CACHING_MS}")
                } else {
                    media.addOption(":network-caching=${SharedLibVlcEngine.NETWORK_CACHING_MS}")
                    media.addOption(":http-user-agent=${OkHttpDownloader.DEFAULT_USER_AGENT}")
                    media.addOption(":http-forward-cookies")
                    val cookies = runCatching {
                        OkHttpDownloader.sharedCookieJar.getCookieString(mediaUri)
                    }.getOrDefault("")
                    if (cookies.isNotBlank()) media.addOption(":http-cookie=$cookies")
                }
                if (forceAvFormatDemux) {
                    media.addOption(":demux=avformat")
                }
                if (forceAudioOnlyOutput) {
                    // Only the final unsupported-video fallback suppresses video at source.
                    // Manual Play as Audio keeps the original media session and video track.
                    media.addOption(":no-video")
                }
                vlcPlayer.media = media
            } finally {
                media.release()
            }

            // Publish the native player to Compose on the main thread. Previously this
            // mutable UI state was written from the VLC worker, and video playback itself
            // waited for AndroidView to create/attach its surface. That made first-launch
            // startup dependent on a later UI recomposition/surface attach.
            val accepted = synchronized(playbackHandlerLock) {
                if (playbackReleased || requestGeneration != playerGeneration) {
                    false
                } else {
                    localAssetDescriptor = descriptor
                    initializationInFlight = false
                    true
                }
            }
            if (!accepted) {
                releaseNativeResources(vlcPlayer, descriptor)
                initializationInFlight = false
                return false
            }

            val initialVolume = if (isMuted) 0 else 100
            val shouldStartPlaying = playIntent
            mainHandler.post {
                if (playbackReleased || requestGeneration != playerGeneration) {
                    postPlayback {
                        releaseNativeResources(vlcPlayer, descriptor)
                    }
                    return@post
                }
                libVlcPlayer = vlcPlayer
                isOutputModeTransitioning = false
                playbackError = null
                isFirstFrameRendered = false
                isPlaying = false
                positionMs = targetPosition
                isPreparing = true
            }

            // Keep every JNI call on the LibVLC worker. The Compose publication is
            // queued first, so subsequent VLC events are handled against the published player.
            if (!playbackReleased && requestGeneration == playerGeneration) {
                runCatching {
                    vlcPlayer.setVolume(initialVolume)
                    if (shouldStartPlaying) vlcPlayer.play() else vlcPlayer.pause()
                }.onFailure {
                    mainHandler.post {
                        if (!playbackReleased && requestGeneration == playerGeneration) {
                            if (!startAudioOnlyFallback()) {
                                isPreparing = false
                                playbackError = "LibVLC could not start this file."
                            }
                        }
                    }
                }
            }
            true
        } catch (_: Throwable) {
            releaseNativeResources(fallbackPlayer, descriptor)
            if (requestGeneration == playerGeneration) initializationInFlight = false
            postToMain {
                if (!playbackReleased && requestGeneration == playerGeneration) {
                    if (!startAudioOnlyFallback()) {
                        isPreparing = false
                        playbackError = "LibVLC could not initialise a decoder for this file."
                    }
                }
            }
            false
        }
    }

    /**
     * Last-resort recovery after both video engines fail: reopen the same item with
     * LibVLC video output disabled so its audio stream can still play.
     */
    private fun startAudioOnlyFallback(): Boolean {
        if (!PlaybackSourceResolver.shouldStartAudioOnlyFallback(
                isVideo = isVideo,
                uri = mediaUri,
                fallbackAlreadyAttempted = audioOnlyFallbackAttempted
            )
        ) return false

        audioOnlyFallbackAttempted = true
        positionMs = currentPositionMs()
        runCatching { player?.pause() }
        forceAudioOnlyOutput = true
        forceMediaRecreation = true
        activeEngine = PlaybackEngine.LIBVLC
        isAudioOnly = true
        isHighResolutionPlaybackBlocked = false
        isFirstFrameRendered = false
        isPlaying = false
        isPreparing = true
        isOutputModeTransitioning = true
        playbackError = "Video decoding is unsupported. Starting audio-only playback…"
        return startLibVlcPlayback()
    }

    /**
     * On a local file, retry a decoder failure once with software decoding, then
     * once with VLC's FFmpeg/avformat demuxer. This is best-effort salvage for
     * damaged headers, unusual containers and files with incomplete indexes.
     */
    private fun recoverLibVlcPlayback(): Boolean {
        // Never retry unsupported 4K/8K local files with full-resolution software decoding.
        if (localHighResolutionVideo && !isAudioOnly) return false
        if (!softwareFallbackAttempted && decoderPreference != PlaybackDecoderPreference.SOFTWARE) {
            softwareFallbackAttempted = true
            decoderPreference = PlaybackDecoderPreference.SOFTWARE
            playbackError = "Retrying with software decoding…"
            isPreparing = true
            return startLibVlcPlayback()
        }

        if (isLocalMediaUri(mediaUri) && !alternateDemuxAttempted) {
            alternateDemuxAttempted = true
            forceAvFormatDemux = true
            playbackError = "Retrying with an alternate container parser…"
            isPreparing = true
            return startLibVlcPlayback()
        }

        return false
    }

    fun selectDecoderPreference(preference: PlaybackDecoderPreference) {
        if (isHighResolutionPlaybackBlocked) return
        if (isUsingLibVlc && decoderPreference == preference && playbackError == null) return
        if (!isUsingLibVlc) {
            positionMs = currentPositionMs()
            runCatching { player?.pause() }
            activeEngine = PlaybackEngine.LIBVLC
        }
        decoderPreference = preference
        forceMediaRecreation = libVlcPlayer != null
        softwareFallbackAttempted = preference == PlaybackDecoderPreference.SOFTWARE
        alternateDemuxAttempted = false
        forceAvFormatDemux = false
        playbackError = when (preference) {
            PlaybackDecoderPreference.AUTOMATIC -> "Switching to automatic decoding…"
            PlaybackDecoderPreference.HARDWARE -> "Switching to hardware decoding…"
            PlaybackDecoderPreference.SOFTWARE -> "Switching to software decoding…"
        }
        isPreparing = true
        startLibVlcPlayback()
    }

    /** Start Media3 for supported sources; the Media3 listener owns guarded fallback. */
    fun startPlayback() {
        if (activeEngine == PlaybackEngine.MEDIA3) {
            startMedia3Playback()
        } else {
            startLibVlcPlayback()
        }
    }

    val canManuallyTranscode: Boolean
        get() = isVideo && isLocalMediaUri(mediaUri) && isHighResolutionPlaybackBlocked

    /**
     * Explicitly bypasses the high-resolution hardware-decoder guard and asks LibVLC
     * to try software decoding. This may be very slow, overheat the device, or fail.
     */
    fun forcePlayAnyway() {
        if (!isVideo || !isLocalMediaUri(mediaUri) || !localHighResolutionVideo ||
            isPreparing || manualTranscodeInProgress
        ) return
        forceHighResolutionPlayback = true
        positionMs = currentPositionMs()
        runCatching { player?.pause() }
        activeEngine = PlaybackEngine.LIBVLC
        decoderPreference = PlaybackDecoderPreference.SOFTWARE
        softwareFallbackAttempted = true
        alternateDemuxAttempted = false
        forceAvFormatDemux = false
        isHighResolutionPlaybackBlocked = false
        playbackError = null
        isPreparing = true
        isPlaying = true
        playIntent = true
        onPlayIntentChangeCallback?.invoke(true)
        startLibVlcPlayback()
    }

    fun suggestedTranscodeFileName(targetHeight: Int): String {
        val rawName = Uri.parse(mediaUri).lastPathSegment
            ?.substringAfterLast('/')
            ?.substringBeforeLast('.')
            ?.takeIf { it.isNotBlank() }
            ?: "video"
        val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
        return "${safeName}_${targetHeight}p.mp4"
    }

    fun startManualTranscode(targetHeight: Int, destinationUri: Uri) {
        if (!canManuallyTranscode || manualTranscodeInProgress) return
        val context = appContext?.applicationContext
        if (context == null) {
            manualTranscodeMessage = "Eye could not access the original video."
            return
        }
        val safeTargetHeight = if (targetHeight <= 720) 720 else 1080
        manualTranscodeInProgress = true
        manualTranscodeMessage = "Preparing the compatible copy…"
        if (Looper.myLooper() == Looper.getMainLooper()) detachLibVlcViews()

        postPlayback {
            releaseLibVlcBlocking()
            val sourceFormat = localVideoFormat
                ?: LocalVideoCompatibilityProbe.inspect(context, mediaUri).videoFormat
            if (sourceFormat == null) {
                mainHandler.post {
                    manualTranscodeInProgress = false
                    manualTranscodeMessage = "Eye could not read this video's format."
                }
                return@postPlayback
            }
            val transcoder = LocalVideoTranscoder(context)
            localVideoTranscoder = transcoder
            transcoder.start(
                sourceUri = mediaUri,
                sourceFormat = sourceFormat,
                targetHeight = safeTargetHeight,
                destination = destinationUri
            ) { _, message ->
                if (!playbackReleased) {
                    manualTranscodeInProgress = false
                    manualTranscodeMessage = message
                    localVideoTranscoder = null
                }
            }
        }
    }

    fun cancelManualTranscode() {
        localVideoTranscoder?.cancel()
    }

    fun refreshTrackOptions() {
        if (!isUsingLibVlc) {
            audioTrackOptions = buildMedia3TrackOptions(C.TRACK_TYPE_AUDIO, PlaybackTrackType.AUDIO)
            subtitleTrackOptions = buildMedia3TrackOptions(C.TRACK_TYPE_TEXT, PlaybackTrackType.SUBTITLE)
            return
        }
        val vlc = libVlcPlayer
        if (vlc == null) {
            audioTrackOptions = emptyList()
            subtitleTrackOptions = emptyList()
            return
        }
        val generation = playerGeneration
        postPlayback {
            if (vlc !== libVlcPlayer || generation != playerGeneration) return@postPlayback

            val selectedAudio = runCatching { vlc.getAudioTrack() }.getOrDefault(-1)
            val selectedSubtitle = runCatching { vlc.getSpuTrack() }.getOrDefault(-1)
            val audioTracks = runCatching { vlc.getAudioTracks()?.toList().orEmpty() }
                .getOrDefault(emptyList())
            val subtitleTracks = runCatching { vlc.getSpuTracks()?.toList().orEmpty() }
                .getOrDefault(emptyList())

            val audioOptions = buildList {
                add(PlaybackTrackOption("audio-off", "Off", selectedAudio == -1, vlcTrackId = -1, isOff = true))
                audioTracks.filter { it.id != -1 }.forEachIndexed { index, track ->
                    add(
                        PlaybackTrackOption(
                            key = "vlc-audio-${track.id}",
                            label = track.name?.takeIf { it.isNotBlank() } ?: "Audio ${index + 1}",
                            selected = track.id == selectedAudio,
                            vlcTrackId = track.id
                        )
                    )
                }
            }
            val subtitleOptions = buildList {
                add(PlaybackTrackOption("subtitle-off", "Off", selectedSubtitle == -1, vlcTrackId = -1, isOff = true))
                subtitleTracks.filter { it.id != -1 }.forEachIndexed { index, track ->
                    add(
                        PlaybackTrackOption(
                            key = "vlc-subtitle-${track.id}",
                            label = track.name?.takeIf { it.isNotBlank() } ?: "Subtitle ${index + 1}",
                            selected = track.id == selectedSubtitle,
                            vlcTrackId = track.id
                        )
                    )
                }
            }

            mainHandler.post {
                if (!playbackReleased && vlc === libVlcPlayer && generation == playerGeneration) {
                    audioTrackOptions = audioOptions
                    subtitleTrackOptions = subtitleOptions
                }
            }
        }
    }

    private fun buildMedia3TrackOptions(
        trackType: Int,
        optionType: PlaybackTrackType
    ): List<PlaybackTrackOption> {
        val groups = player?.currentTracks?.groups ?: return emptyList()
        val options = mutableListOf<PlaybackTrackOption>()
        groups.forEachIndexed { groupIndex, group ->
            if (group.type != trackType) return@forEachIndexed
            for (trackIndex in 0 until group.length) {
                if (!group.isTrackSupported(trackIndex)) continue
                val format = group.getTrackFormat(trackIndex)
                val language = format.language
                    ?.takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
                    ?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage() }
                val prefix = if (optionType == PlaybackTrackType.AUDIO) "Audio" else "Subtitle"
                val label = format.label?.toString()?.takeIf { it.isNotBlank() }
                    ?: language?.takeIf { it.isNotBlank() }
                    ?: "$prefix ${options.size + 1}"
                options.add(
                    PlaybackTrackOption(
                        key = "media3-${optionType.name.lowercase()}-$groupIndex-$trackIndex",
                        label = label,
                        selected = group.isTrackSelected(trackIndex),
                        mediaTrackGroup = group.mediaTrackGroup,
                        mediaTrackIndex = trackIndex
                    )
                )
            }
        }
        return buildList {
            add(
                PlaybackTrackOption(
                    key = "media3-${optionType.name.lowercase()}-off",
                    label = "Off",
                    selected = options.none { it.selected },
                    isOff = true
                )
            )
            addAll(options)
        }
    }

    fun selectTrack(type: PlaybackTrackType, option: PlaybackTrackOption) {
        if (!isUsingLibVlc) {
            val exo = player ?: return
            val trackType = if (type == PlaybackTrackType.AUDIO) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
            val builder = exo.trackSelectionParameters.buildUpon()
            val group = option.mediaTrackGroup
            if (group == null || option.isOff) {
                builder.setTrackTypeDisabled(trackType, true)
            } else {
                builder
                    .setTrackTypeDisabled(trackType, false)
                    .setOverrideForType(TrackSelectionOverride(group, listOf(option.mediaTrackIndex)))
            }
            exo.trackSelectionParameters = builder.build()
            refreshTrackOptions()
            return
        }

        val vlc = libVlcPlayer ?: return
        val trackId = option.vlcTrackId ?: -1
        postPlayback {
            if (vlc !== libVlcPlayer) return@postPlayback
            if (type == PlaybackTrackType.AUDIO) vlc.setAudioTrack(trackId)
            else vlc.setSpuTrack(trackId)
            refreshTrackOptions()
        }
    }

    fun attachLibVlcViews(layout: VLCVideoLayout, owner: Any) {
        val vlc = libVlcPlayer ?: return
        if (libVlcViewsAttached && libVlcViewsOwner !== owner) {
            runCatching { vlc.detachViews() }
            libVlcViewsAttached = false
            libVlcViewsOwner = null
        }
        if (!libVlcViewsAttached) {
            runCatching { vlc.attachViews(layout, null, true, true) }
                .onFailure {
                    mainHandler.post {
                        if (!playbackReleased && vlc === libVlcPlayer) {
                            playbackError = "LibVLC could not attach the video surface."
                            isPreparing = false
                        }
                    }
                    return
                }
            libVlcViewsAttached = true
            libVlcViewsOwner = owner
        }
    }

    fun detachLibVlcViews(owner: Any? = null) {
        if (!libVlcViewsAttached) return
        if (owner != null && libVlcViewsOwner !== owner) return
        runCatching { libVlcPlayer?.detachViews() }
        libVlcViewsAttached = false
        libVlcViewsOwner = null
    }

    private fun releaseLibVlcBlocking() {
        val player = libVlcPlayer
        val descriptor = localAssetDescriptor
        localAssetDescriptor = null
        postToMain {
            if (libVlcPlayer === player) {
                libVlcPlayer = null
            }
        }
        releaseNativeResources(player, descriptor)
    }

    fun releasePlayback() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { releasePlayback() }
            return
        }
        if (!media3Released) {
            media3Released = true
            player?.removeListener(media3Listener)
            runCatching { player?.stop() }
            runCatching { player?.release() }
        }
        releaseLibVlc()
    }

    fun releaseLibVlc() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { releaseLibVlc() }
            return
        }
        if (playbackReleased) return
        abandonAudioFocus()
        detachLibVlcViews()
        localVideoTranscoder?.cancel()
        localVideoTranscoder = null

        var player: VlcMediaPlayer? = null
        var descriptor: AssetFileDescriptor? = null
        synchronized(playbackHandlerLock) {
            if (playbackReleased) return
            playbackReleased = true
            playerGeneration++
            player = libVlcPlayer
            descriptor = localAssetDescriptor
            libVlcPlayer = null
            localAssetDescriptor = null
            isPlaying = false
            audioTrackOptions = emptyList()
            subtitleTrackOptions = emptyList()
        }

        val worker = synchronized(playbackHandlerLock) { playbackWorker }
        val thread = synchronized(playbackHandlerLock) { playbackThread }
        if (worker != null) {
            worker.post {
                releaseNativeResources(player, descriptor)
                thread?.quitSafely()
                synchronized(playbackHandlerLock) {
                    if (playbackThread === thread) {
                        playbackThread = null
                        playbackWorker = null
                    }
                }
            }
        } else {
            releaseNativeResources(player, descriptor)
        }
    }

    /**
     * Changes only the rendered output. Media3 disables its video track while
     * LibVLC keeps the same player and lets the VLCVideoLayout surface lifecycle
     * disable/re-enable video output as the viewer swaps the surface for the disc.
     */
    fun setAudioOnlyMode(enabled: Boolean) {
        if (!isVideo || isAudioOnly == enabled) return
        isAudioOnly = enabled
        isHighResolutionPlaybackBlocked = false
        playbackError = null

        if (!enabled && forceAudioOnlyOutput) {
            // The automatic compatibility fallback used :no-video at media creation.
            // Recreate without that option when the user explicitly restores video.
            forceAudioOnlyOutput = false
            initializationInFlight = false
            playerGeneration++
            forceMediaRecreation = libVlcPlayer != null
            isOutputModeTransitioning = true
            isPreparing = true
            isFirstFrameRendered = false
            startLibVlcPlayback()
            return
        }

        val exo = player
        if (!isUsingLibVlc && exo != null) {
            exo.trackSelectionParameters = exo.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, enabled)
                .build()
            isPreparing = exo.playbackState == Player.STATE_BUFFERING
            isOutputModeTransitioning = false
            isFirstFrameRendered = enabled
            return
        }

        if (libVlcPlayer == null && appContext != null) {
            // The high-resolution recovery action can request audio before a
            // LibVLC player exists. Start that audio session without video output.
            isOutputModeTransitioning = true
            isPreparing = true
            isFirstFrameRendered = false
            startLibVlcPlayback()
            return
        }

        // Do not reopen an active LibVLC player. Removing VideoPlayerSurface
        // detaches its VLCVideoLayout; restoring it reattaches video output while
        // preserving the current audio session, position, rate and selected tracks.
        isOutputModeTransitioning = false
        isFirstFrameRendered = enabled
    }

    fun toggleFullscreen() {
        isFullscreen = !isFullscreen
    }
}
/**
 * Creates the Media3-first playback state. Local files and common streaming containers use
 * Media3 where supported; unsupported source protocols start directly in LibVLC. Recoverable
 * decoder, manifest and container errors switch the same playback session to LibVLC.
 */
@Composable
fun rememberViewerVideoState(
    uri: String,
    isVideo: Boolean,
    showControls: Boolean,
    isAudio: Boolean = false,
    mimeType: String? = null,
    sessionPlayIntent: Boolean = true,
    initialDurationMs: Long = 0L,
    onPlayIntentChange: (Boolean) -> Unit = {}
): ViewerVideoState {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivityForPictureInPicture() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefersLibVlc = remember(uri) { PlaybackSourceResolver.prefersLibVlc(uri) }

    val media3Player = remember(uri, isVideo, isAudio, mimeType, prefersLibVlc) {
        if ((isVideo || isAudio) && !prefersLibVlc) {
            runCatching {
                val loadControl = DefaultLoadControl.Builder()
                    .setBufferDurationsMs(1_000, 3_000, 100, 250)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()
                val httpFactory = OkHttpDataSource.Factory(OkHttpDownloader.client)
                    .setUserAgent(OkHttpDownloader.DEFAULT_USER_AGENT)
                val upstreamFactory = DefaultDataSource.Factory(context, httpFactory)
                val mediaSourceFactory = DefaultMediaSourceFactory(context)
                    .setDataSourceFactory(upstreamFactory)
                val sourceType = PlaybackSourceResolver.resolve(uri, mimeType)
                val mediaItem = Media3MediaItem.Builder()
                    .setUri(Uri.parse(uri))
                    .apply {
                        when (sourceType) {
                            PlaybackSourceType.HLS -> setMimeType(MimeTypes.APPLICATION_M3U8)
                            PlaybackSourceType.DASH -> setMimeType(MimeTypes.APPLICATION_MPD)
                            PlaybackSourceType.PROGRESSIVE -> Unit
                        }
                    }
                    .build()
                ExoPlayer.Builder(context)
                    .setMediaSourceFactory(mediaSourceFactory)
                    .setLoadControl(loadControl)
                    .build()
                    .apply {
                        setMediaItem(mediaItem)
                        repeatMode = if (sourceType == PlaybackSourceType.PROGRESSIVE) {
                            Player.REPEAT_MODE_ONE
                        } else {
                            Player.REPEAT_MODE_OFF
                        }
                        videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                    }
            }.getOrNull()
        } else null
    }

    val state = remember(uri, isVideo, isAudio, media3Player) {
        ViewerVideoState(
            isVideo = isVideo,
            isAudio = isAudio,
            initialPlayIntent = sessionPlayIntent,
            onPlayIntentChange = onPlayIntentChange,
            appContext = context.applicationContext,
            mediaUri = uri,
            initialDurationMs = initialDurationMs,
            player = media3Player,
            initialEngine = if (media3Player != null) PlaybackEngine.MEDIA3 else PlaybackEngine.LIBVLC
        )
    }

    LaunchedEffect(state, uri, isVideo, isAudio) {
        if (isVideo || isAudio) state.startPlayback()
    }

    DisposableEffect(state) {
        onDispose { state.releasePlayback() }
    }

    DisposableEffect(lifecycleOwner, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_PAUSE) {
                val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    activity?.isInPictureInPictureMode == true
                val inMultiWindow = activity?.isInMultiWindowMode == true
                if (shouldPausePlaybackForLifecycle(inPip, inMultiWindow)) {
                    state.pauseForLifecycle()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(context, state, isVideo, isAudio) {
        if (!isVideo && !isAudio) {
            onDispose { }
        } else {
            val appCtx = context.applicationContext
            val noisyReceiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && state.isPlaying) {
                        state.pauseForLifecycle()
                    }
                }
            }
            ContextCompat.registerReceiver(
                appCtx,
                noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            onDispose { runCatching { appCtx.unregisterReceiver(noisyReceiver) } }
        }
    }

    LaunchedEffect(state, showControls) {
        if (!showControls) return@LaunchedEffect
        while (state.isPlayable && isActive) {
            state.refreshProgress()
            delay(250L)
        }
    }

    return state
}

/**
 * Concave edge used by the full-height seek feedback scrim.
 *
 * Implemented with Shape.createOutline rather than GenericShape to remain
 * compatible with the Compose UI graphics version used by this project.
 */
private class CurvedSeekFeedbackShape(
    private val isForward: Boolean
) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        val path = androidx.compose.ui.graphics.Path().apply {
            // A softened version of the reference curve: reduce the
            // top/bottom inset and Bézier control offset while keeping the
            // central tip fixed at the midpoint of the video.
            val inset = size.width * 0.14f
            val control = size.width * 0.04f
            if (isForward) {
                moveTo(inset, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width, size.height)
                lineTo(inset, size.height)
                cubicTo(
                    control, size.height * 0.811f,
                    0f, size.height * 0.617f,
                    0f, size.height * 0.5f
                )
                cubicTo(
                    0f, size.height * 0.322f,
                    control, size.height * 0.15f,
                    inset, 0f
                )
            } else {
                moveTo(0f, 0f)
                lineTo(size.width - inset, 0f)
                cubicTo(
                    size.width - control, size.height * 0.15f,
                    size.width, size.height * 0.322f,
                    size.width, size.height * 0.5f
                )
                cubicTo(
                    size.width, size.height * 0.617f,
                    size.width - control, size.height * 0.811f,
                    size.width - inset, size.height
                )
                lineTo(0f, size.height)
            }
            close()
        }
        return androidx.compose.ui.graphics.Outline.Generic(path)
    }
}

/**
 * Full-height curved seek feedback matching YouTube's double-tap gesture treatment.
 * The caller owns the BoxScope positioning so this helper remains reusable and
 * does not depend on a local composable's implicit receiver.
 */
@Composable
private fun SeekGestureOverlay(
    isForward: Boolean,
    feedback: String?,
    amountSeconds: Long,
    version: Int,
    modifier: Modifier,
    onTapSeek: () -> Unit
) {
    val isVisible = feedback == if (isForward) "+10s" else "−10s"
    val shape = remember(isForward) { CurvedSeekFeedbackShape(isForward) }
    val actionLabel = if (isForward) "Skip forward $amountSeconds seconds"
        else "Rewind $amountSeconds seconds"

    // Every seek increments version. Restart the pulse from its current value so
    // closely repeated taps feel continuous instead of flashing or remounting.
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(version, isVisible) {
        if (isVisible) {
            pulse.animateTo(1f, animationSpec = tween(95))
            pulse.animateTo(0f, animationSpec = tween(225))
        } else {
            pulse.snapTo(0f)
        }
    }

    AnimatedVisibility(
        visible = isVisible,
        modifier = modifier,
        enter = fadeIn(animationSpec = tween(100)),
        exit = fadeOut(animationSpec = tween(220))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Pivot on the screen's outer edge: the curved inner edge briefly
                // pushes into the video, then settles back to its resting geometry.
                .graphicsLayer {
                    val expansion = pulse.value
                    val panelScale = 1f + expansion * 0.055f
                    scaleX = panelScale
                    scaleY = 1f + expansion * 0.012f
                    // Anchor the pulse at the inner apex so the curved boundary
                    // sweeps outward, matching the direction of the seek arrows.
                    transformOrigin = if (isForward) {
                        TransformOrigin(0f, 0.5f)
                    } else {
                        TransformOrigin(1f, 0.5f)
                    }
                }
                .clip(shape)
                .background(Color.Black.copy(alpha = 0.28f + pulse.value * 0.08f))
                // The curved scrim is a full-panel seek target, not just decoration.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = androidx.compose.ui.semantics.Role.Button,
                    onClick = onTapSeek
                )
                .semantics { contentDescription = actionLabel },
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.62f)
                    .then(
                        if (isForward) Modifier.padding(start = 22.dp)
                        else Modifier.padding(end = 22.dp)
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // The arrows have their own 48dp target and move a few dp in the
                // seek direction on each pulse while remaining inside the scrim.
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = actionLabel }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = androidx.compose.ui.semantics.Role.Button,
                            onClick = onTapSeek
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(
                        modifier = Modifier
                            .size(width = 34.dp, height = 20.dp)
                            .graphicsLayer {
                                translationX = (if (isForward) 1f else -1f) *
                                    4.dp.toPx() * pulse.value
                            }
                    ) {
                        val arrowWidth = size.width * (15f / 34f)
                        val secondArrowStart = size.width * (19f / 34f)

                        fun arrowPath(left: Float): Path = Path().apply {
                            if (isForward) {
                                moveTo(left, 0f)
                                lineTo(left, size.height)
                                lineTo(left + arrowWidth, size.height / 2f)
                            } else {
                                moveTo(left + arrowWidth, 0f)
                                lineTo(left + arrowWidth, size.height)
                                lineTo(left, size.height / 2f)
                            }
                            close()
                        }

                        drawPath(arrowPath(0f), Color.White)
                        drawPath(arrowPath(secondArrowStart), Color.White)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                AnimatedContent(
                    targetState = amountSeconds,
                    label = "seek feedback amount"
                ) { displayedAmount ->
                    Text(
                        text = "$displayedAmount seconds",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = Color.White
                    )
                }
            }
        }
    }
}

/**
 * AndroidView host for the active Media3 or LibVLC video output within the HorizontalPager.
 */
@Composable
fun VideoPlayerSurface(
    videoState: ViewerVideoState,
    modifier: Modifier = Modifier
) {
    if (!videoState.isVideo) return

    var showTranscodeOptions by remember(videoState) { mutableStateOf(false) }
    var requestedTranscodeHeight by remember(videoState) { mutableIntStateOf(1080) }
    val createTranscodeDocument = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { destination ->
        if (destination != null) {
            videoState.startManualTranscode(requestedTranscodeHeight, destination)
        }
    }

    if (!videoState.isPlayable) {
        // Keep the poster during ordinary initialization. A rejected high-resolution
        // local file gets a pure black surface, a clear reason, and an explicit conversion action.
        val visibleError = videoState.playbackError?.takeIf { !videoState.isPreparing }
        if (visibleError != null) {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .then(
                        if (videoState.isHighResolutionPlaybackBlocked) Modifier.background(Color.Black)
                        else Modifier
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = visibleError,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (videoState.canManuallyTranscode) {
                        Button(
                            onClick = { videoState.setAudioOnlyMode(true) },
                            enabled = !videoState.isPreparing && !videoState.manualTranscodeInProgress
                        ) {
                            Text("Play as audio")
                        }
                        Button(
                            onClick = { videoState.forcePlayAnyway() },
                            enabled = !videoState.isPreparing && !videoState.manualTranscodeInProgress
                        ) {
                            Text("Force play anyway")
                        }
                        if (videoState.manualTranscodeInProgress) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                                Text("Transcoding…", color = Color.White)
                                TextButton(onClick = { videoState.cancelManualTranscode() }) {
                                    Text("Cancel", color = Color.White)
                                }
                            }
                        } else {
                            Button(onClick = { showTranscodeOptions = true }) {
                                Text("Create compatible copy")
                            }
                        }
                        videoState.manualTranscodeMessage?.let { message ->
                            Text(
                                text = message,
                                color = Color.White.copy(alpha = 0.82f),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
        if (showTranscodeOptions) {
            AlertDialog(
                onDismissRequest = { showTranscodeOptions = false },
                title = { Text("Create a compatible copy") },
                text = {
                    Text(
                        "The original will remain unchanged. Choose a resolution and save location. " +
                            "Manual conversion can take time and use significant battery and storage."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        requestedTranscodeHeight = 1080
                        showTranscodeOptions = false
                        createTranscodeDocument.launch(videoState.suggestedTranscodeFileName(1080))
                    }) { Text("1080p") }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            requestedTranscodeHeight = 720
                            showTranscodeOptions = false
                            createTranscodeDocument.launch(videoState.suggestedTranscodeFileName(720))
                        }) { Text("720p") }
                        TextButton(onClick = { showTranscodeOptions = false }) {
                            Text("Cancel")
                        }
                    }
                }
            )
        }
        return
    }

    if (videoState.isOutputModeTransitioning) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
        }
        return
    }

    // Keep the cached poster underneath and fade the first rendered video frame in over it.
    // SurfaceView alpha is supported on API 26+, which is this app's minimum Android version.
    val surfaceAlpha by animateFloatAsState(
        targetValue = if (videoState.isFirstFrameRendered) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "video_frame_handoff"
    )
    val isFullscreen = videoState.isFullscreen
    val vlcPlayer = videoState.libVlcPlayer
    val media3Player = videoState.player
    val resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    val playerBackground = if (isFullscreen) {
        android.graphics.Color.BLACK
    } else {
        android.graphics.Color.TRANSPARENT
    }

    val seekFeedbackVersion = videoState.seekFeedbackVersion
    LaunchedEffect(videoState.seekFeedback, seekFeedbackVersion) {
        val message = videoState.seekFeedback ?: return@LaunchedEffect
        delay(650L)
        videoState.clearSeekFeedback(seekFeedbackVersion, message)
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        if (videoState.isUsingLibVlc) {
            val activeVlc = vlcPlayer
            if (activeVlc != null) {
                val surfaceOwner = remember(activeVlc) { Any() }
                key(activeVlc) {
                    AndroidView(
                        factory = { ctx ->
                            VLCVideoLayout(ctx).apply {
                                videoState.attachLibVlcViews(this, surfaceOwner)
                                if (!videoState.isPlaying && videoState.isFirstFrameRendered) {
                                    videoState.nudgePausedSurfaceFrame()
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(surfaceAlpha)
                    )
                }
                DisposableEffect(activeVlc, surfaceOwner) {
                    onDispose { videoState.detachLibVlcViews(surfaceOwner) }
                }
            }
        } else if (media3Player != null) {
            key(media3Player) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = media3Player
                            if (!videoState.isPlaying && videoState.isFirstFrameRendered) {
                                videoState.nudgePausedSurfaceFrame()
                            }
                            useController = false
                            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                            this.resizeMode = resizeMode
                            setShutterBackgroundColor(playerBackground)
                            setBackgroundColor(playerBackground)
                            isClickable = false
                            isFocusable = false
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(surfaceAlpha),
                    update = { view ->
                        if (view.player !== media3Player) view.player = media3Player
                        view.useController = false
                        view.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        view.resizeMode = resizeMode
                        view.setShutterBackgroundColor(playerBackground)
                        view.setBackgroundColor(playerBackground)
                    }
                )
            }
        }

        if (videoState.isSpeedBoostActive) {
            // Keep the temporary 2× indicator out of the viewing area.
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp),
                color = Color.Black.copy(alpha = 0.56f),
                contentColor = Color.White,
                shape = RoundedCornerShape(50),
                tonalElevation = 0.dp
            ) {
                Text(
                    text = "2×",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = Color.White
                )
            }
        }

        // YouTube-style curved side scrim. The concave edge is kept in the
        // foreground so the feedback reads as a full-height gesture response.
        val currentSeekFeedback = videoState.seekFeedback
        val currentSeekFeedbackAmountSeconds = (videoState.seekFeedbackAmountMs / 1_000L).coerceAtLeast(10L)
        val currentSeekFeedbackVersion = videoState.seekFeedbackVersion

        SeekGestureOverlay(
            isForward = false,
            feedback = currentSeekFeedback,
            amountSeconds = currentSeekFeedbackAmountSeconds,
            version = currentSeekFeedbackVersion,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth(0.528f)
                .fillMaxHeight(),
            onTapSeek = {
                val nextAmount = nextSeekFeedbackAmountMs(
                    currentFeedback = videoState.seekFeedback,
                    currentAmountMs = videoState.seekFeedbackAmountMs,
                    isForward = false
                )
                videoState.seekBy(deltaMs = -10_000L, feedbackAmountMs = nextAmount)
            }
        )
        SeekGestureOverlay(
            isForward = true,
            feedback = currentSeekFeedback,
            amountSeconds = currentSeekFeedbackAmountSeconds,
            version = currentSeekFeedbackVersion,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxWidth(0.528f)
                .fillMaxHeight(),
            onTapSeek = {
                val nextAmount = nextSeekFeedbackAmountMs(
                    currentFeedback = videoState.seekFeedback,
                    currentAmountMs = videoState.seekFeedbackAmountMs,
                    isForward = true
                )
                videoState.seekBy(deltaMs = 10_000L, feedbackAmountMs = nextAmount)
            }
        )
    }
}

/**
 * Floating video playback controller bar overlay (Play/Pause, timestamps, seek slider, mute, fullscreen).
 * Features spacious touch targets, adaptive seek slider compression, distinct adjacent buttons,
 * and clean translucent styling that never overlaps surrounding action bars.
 */
@Composable
fun VideoPlayerControlsBar(
    videoState: ViewerVideoState,
    onEnterPictureInPicture: (() -> Unit)? = null,
    onUserInteraction: (() -> Unit)? = null,
    onOverlayOpenChanged: ((Boolean) -> Unit)? = null,
    onExitFullscreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (!videoState.isPlayableMedia) return

    var menuExpanded by remember { mutableStateOf(false) }
    var trackDialog by remember { mutableStateOf<PlaybackTrackType?>(null) }
    var isScrubbing by remember { mutableStateOf(false) }

    LaunchedEffect(menuExpanded, trackDialog, isScrubbing) {
        onOverlayOpenChanged?.invoke(menuExpanded || trackDialog != null || isScrubbing)
    }
    DisposableEffect(videoState) {
        onDispose {
            videoState.isUserScrubbing = false
            onOverlayOpenChanged?.invoke(false)
        }
    }

    val position = videoState.positionMs
    val duration = videoState.durationMs.coerceAtLeast(1L)
    val isPlaying = videoState.isPlaying
    val isMuted = videoState.isMuted
    val isFullscreen = videoState.isFullscreen
    val controlContentColor = if (isFullscreen) {
        Color.White
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onUserInteraction?.invoke() }
            )
            .padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(26.dp),
        color = Color.Transparent,
        contentColor = controlContentColor,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (videoState.isPlayable) {
                IconButton(
                    onClick = { onUserInteraction?.invoke(); videoState.togglePlayPause() },
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause media" else "Play media",
                        tint = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Text(
                    text = formatTime(position),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = controlContentColor,
                    maxLines = 1
                )

                Slider(
                    value = position.toFloat().coerceAtMost(duration.toFloat()),
                    onValueChange = {
                        isScrubbing = true
                        videoState.isUserScrubbing = true
                        onUserInteraction?.invoke()
                        videoState.positionMs = it.toLong()
                    },
                    onValueChangeFinished = {
                        isScrubbing = false
                        videoState.isUserScrubbing = false
                        onUserInteraction?.invoke()
                        videoState.seekTo(videoState.positionMs)
                    },
                    valueRange = 0f..duration.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = controlContentColor,
                        activeTrackColor = controlContentColor,
                        inactiveTrackColor = controlContentColor.copy(alpha = 0.38f)
                    ),
                    modifier = Modifier
                        .weight(1f, fill = true)
                        .padding(horizontal = 2.dp)
                )

                Text(
                    text = formatTime(videoState.durationMs),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = controlContentColor.copy(alpha = 0.82f),
                    maxLines = 1
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = { onUserInteraction?.invoke(); videoState.toggleMute() },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isMuted) "Unmute media" else "Mute media",
                            tint = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    if (onEnterPictureInPicture != null) {
                        IconButton(
                            onClick = onEnterPictureInPicture,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PictureInPictureAlt,
                                contentDescription = "Enter picture-in-picture",
                                tint = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            onUserInteraction?.invoke()
                            if (isFullscreen && onExitFullscreen != null) {
                                onExitFullscreen()
                            } else {
                                videoState.toggleFullscreen()
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = if (isFullscreen) "Exit fullscreen" else "Enter fullscreen",
                            tint = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            Box {
                IconButton(
                    onClick = { onUserInteraction?.invoke(); menuExpanded = true },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Playback options",
                        tint = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    if (videoState.isVideo) {
                        DropdownMenuItem(
                            text = { Text(if (videoState.isAudioOnly) "Play as video" else "Play as audio") },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (videoState.isAudioOnly) Icons.Default.Videocam else Icons.Default.Audiotrack,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                videoState.setAudioOnlyMode(!videoState.isAudioOnly)
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (videoState.decoderPreference == PlaybackDecoderPreference.HARDWARE) {
                                    "✓  Hardware decoding"
                                } else "Hardware decoding"
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            videoState.selectDecoderPreference(PlaybackDecoderPreference.HARDWARE)
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (videoState.decoderPreference == PlaybackDecoderPreference.SOFTWARE) {
                                    "✓  Software decoding"
                                } else "Software decoding"
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            videoState.selectDecoderPreference(PlaybackDecoderPreference.SOFTWARE)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Audio track") },
                        onClick = {
                            menuExpanded = false
                            videoState.refreshTrackOptions()
                            trackDialog = PlaybackTrackType.AUDIO
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Subtitles") },
                        onClick = {
                            menuExpanded = false
                            videoState.refreshTrackOptions()
                            trackDialog = PlaybackTrackType.SUBTITLE
                        }
                    )
                }
            }
        }
    }

    val activeDialogType = trackDialog
    if (activeDialogType != null) {
        val options = if (activeDialogType == PlaybackTrackType.AUDIO) {
            videoState.audioTrackOptions
        } else {
            videoState.subtitleTrackOptions
        }
        val availableTrackCount = options.count { !it.isOff }
        AlertDialog(
            onDismissRequest = { trackDialog = null },
            title = {
                Text(if (activeDialogType == PlaybackTrackType.AUDIO) "Audio track" else "Subtitles")
            },
            text = {
                if (availableTrackCount == 0) {
                    Text(
                        if (activeDialogType == PlaybackTrackType.AUDIO) {
                            "No alternate audio tracks have been reported by the active player."
                        } else {
                            "No embedded subtitle tracks have been reported by the active player."
                        }
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        options.forEach { option ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        videoState.selectTrack(activeDialogType, option)
                                        trackDialog = null
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = option.selected,
                                    onClick = {
                                        videoState.selectTrack(activeDialogType, option)
                                        trackDialog = null
                                    }
                                )
                                Text(
                                    text = option.label,
                                    modifier = Modifier.padding(start = 8.dp),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { trackDialog = null }) {
                    Text("Close")
                }
            }
        )
    }
}

private fun Context.findActivityForPictureInPicture(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun formatTime(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0L)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
