@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.amresalehin.emregallery.ui

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.amresalehin.emregallery.data.OkHttpDownloader
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media as VlcMedia
import org.videolan.libvlc.MediaPlayer as VlcMediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * State holder for video playback in the media viewer.
 * Respects session-wide playback intent so manually paused videos don't autoplay when swiping.
 */
enum class PlaybackEngine { MEDIA3, LIBVLC }

/**
 * Shared playback state for Media3 and LibVLC.
 *
 * Media3 stays primary. LibVLC is initialized only once, and only after a decoder,
 * container, or manifest failure that is eligible for a non-DRM fallback.
 */
@Stable
class ViewerVideoState(
    val player: ExoPlayer?,
    val isVideo: Boolean,
    initialPlayIntent: Boolean,
    private val onPlayIntentChange: (Boolean) -> Unit,
    private val appContext: Context? = null,
    private val mediaUri: String = ""
) {
    var isFirstFrameRendered by mutableStateOf(false)
    var isPlaying by mutableStateOf(if (isVideo && player != null) initialPlayIntent else false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var isMuted by mutableStateOf(false)
    var isFullscreen by mutableStateOf(false)
    var isSpeedBoostActive by mutableStateOf(false)
    var gestureFeedbackText by mutableStateOf<String?>(null)
    var activeEngine by mutableStateOf(PlaybackEngine.MEDIA3)
        private set
    var playbackError by mutableStateOf<String?>(null)
        private set
    var libVlcPlayer: VlcMediaPlayer? by mutableStateOf(null)
        private set

    private var libVlc: LibVLC? = null
    private var localAssetDescriptor: AssetFileDescriptor? = null
    private var libVlcViewsAttached = false
    private var libVlcPlaybackStarted = false
    private var fallbackAttempted = false
    private var playIntent = initialPlayIntent
    private var fallbackStartPositionMs = 0L

    val isUsingLibVlc: Boolean
        get() = activeEngine == PlaybackEngine.LIBVLC

    val isPlayable: Boolean
        get() = playbackError == null && if (isUsingLibVlc) libVlcPlayer != null else player != null

    fun togglePlayPause() {
        val targetPlay = !isPlaying
        if (isUsingLibVlc) {
            val vlc = libVlcPlayer
            if (targetPlay) vlc?.play() else vlc?.pause()
        } else {
            if (targetPlay) player?.play() else player?.pause()
        }
        playIntent = targetPlay
        isPlaying = targetPlay
        onPlayIntentChange(targetPlay)
        gestureFeedbackText = if (targetPlay) "Play" else "Pause"
    }

    fun pauseForLifecycle() {
        if (isUsingLibVlc) libVlcPlayer?.pause() else player?.pause()
    }

    fun seekTo(position: Long) {
        val safePosition = position.coerceAtLeast(0L)
        positionMs = safePosition
        if (isUsingLibVlc) {
            libVlcPlayer?.setTime(safePosition)
        } else {
            player?.seekTo(safePosition)
        }
    }

    fun seekBy(deltaMs: Long) {
        if (!isPlayable) return
        val current = currentPositionMs()
        val maxPosition = currentDurationMs().takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = if (deltaMs < 0L) {
            (current + deltaMs).coerceAtLeast(0L)
        } else {
            (current + deltaMs).coerceAtMost(maxPosition)
        }
        seekTo(target)
        gestureFeedbackText = if (deltaMs < 0L) "−10s" else "+10s"
    }

    fun setPlaybackSpeed(speed: Float) {
        val safeSpeed = speed.coerceIn(0.25f, 3f)
        if (isUsingLibVlc) {
            libVlcPlayer?.setRate(safeSpeed)
        } else {
            player?.setPlaybackParameters(PlaybackParameters(safeSpeed))
        }
        isSpeedBoostActive = safeSpeed > 1.01f
    }

    fun toggleMute() {
        val newMuted = !isMuted
        isMuted = newMuted
        if (isUsingLibVlc) {
            libVlcPlayer?.setVolume(if (newMuted) 0 else 100)
        } else {
            player?.volume = if (newMuted) 0f else 1f
        }
    }

    fun currentPositionMs(): Long = if (isUsingLibVlc) {
        runCatching { libVlcPlayer?.time?.coerceAtLeast(0L) ?: positionMs }.getOrDefault(positionMs)
    } else {
        player?.currentPosition?.coerceAtLeast(0L) ?: positionMs
    }

    fun currentDurationMs(): Long = if (isUsingLibVlc) {
        runCatching { libVlcPlayer?.length?.coerceAtLeast(0L) ?: durationMs }.getOrDefault(durationMs)
    } else {
        player?.duration?.takeIf { it > 0L } ?: durationMs
    }

    fun refreshProgress() {
        val current = currentPositionMs()
        val length = currentDurationMs()
        if (current >= 0L) positionMs = current
        if (length > 0L) durationMs = length
        if (isUsingLibVlc) {
            isPlaying = runCatching { libVlcPlayer?.isPlaying == true }.getOrDefault(false)
        }
    }

    /**
     * Initializes LibVLC only for failures it can realistically recover from.
     * DRM failures and transport/authentication failures never trigger this fallback.
     */
    fun tryStartLibVlcFallback(error: PlaybackException): Boolean {
        if (fallbackAttempted) return false
        if (!PlaybackSourceResolver.shouldAttemptLibVlcFallback(error.errorCode, mediaUri)) {
            playbackError = "Unable to play this media (error ${error.errorCode})."
            return false
        }

        val context = appContext?.applicationContext
        if (context == null) {
            playbackError = "Alternative playback is unavailable."
            return false
        }

        fallbackAttempted = true
        var descriptor: AssetFileDescriptor? = null
        var instance: LibVLC? = null
        var fallbackPlayer: VlcMediaPlayer? = null

        return try {
            val currentPosition = player?.currentPosition?.coerceAtLeast(0L) ?: positionMs
            fallbackStartPositionMs = currentPosition
            val vlcInstance = LibVLC(
                context,
                arrayListOf(
                    "--no-video-title-show",
                    "--network-caching=1000"
                )
            )
            instance = vlcInstance
            val vlcPlayer = VlcMediaPlayer(vlcInstance)
            fallbackPlayer = vlcPlayer

            val mainHandler = Handler(Looper.getMainLooper())
            vlcPlayer.setEventListener { event ->
                val update = Runnable {
                    when (event.type) {
                        VlcMediaPlayer.Event.Playing -> {
                            isPlaying = true
                            if (fallbackStartPositionMs > 0L) {
                                vlcPlayer.setTime(fallbackStartPositionMs)
                                fallbackStartPositionMs = 0L
                            }
                            if (!playIntent) vlcPlayer.pause()
                            if (!isVideo) isFirstFrameRendered = true
                        }
                        VlcMediaPlayer.Event.Paused,
                        VlcMediaPlayer.Event.Stopped -> isPlaying = false
                        VlcMediaPlayer.Event.TimeChanged ->
                            positionMs = event.timeChanged.coerceAtLeast(0L)
                        VlcMediaPlayer.Event.LengthChanged ->
                            durationMs = event.lengthChanged.coerceAtLeast(0L)
                        VlcMediaPlayer.Event.Vout ->
                            if (event.voutCount > 0) isFirstFrameRendered = true
                        VlcMediaPlayer.Event.EncounteredError -> {
                            isPlaying = false
                            playbackError = "The alternative decoder could not play this media."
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
                VlcMedia(vlcInstance, parsedUri)
            }

            try {
                media.addOption(":http-user-agent=${OkHttpDownloader.DEFAULT_USER_AGENT}")
                media.addOption(":network-caching=1000")
                vlcPlayer.media = media
            } finally {
                media.release()
            }

            localAssetDescriptor = descriptor
            libVlc = vlcInstance
            libVlcPlayer = vlcPlayer
            activeEngine = PlaybackEngine.LIBVLC
            playbackError = null
            true
        } catch (_: Throwable) {
            runCatching { fallbackPlayer?.stop() }
            runCatching { fallbackPlayer?.release() }
            runCatching { instance?.release() }
            runCatching { descriptor?.close() }
            playbackError = "Media3 and the alternative decoder could not play this media."
            false
        }
    }

    fun attachLibVlcViews(layout: VLCVideoLayout) {
        val vlc = libVlcPlayer ?: return
        if (!libVlcViewsAttached) {
            vlc.attachViews(layout, null, true, true)
            libVlcViewsAttached = true
        }
        if (!libVlcPlaybackStarted) {
            libVlcPlaybackStarted = true
            vlc.play()
        }
    }

    fun detachLibVlcViews() {
        if (!libVlcViewsAttached) return
        runCatching { libVlcPlayer?.detachViews() }
        libVlcViewsAttached = false
    }

    fun releaseLibVlc() {
        detachLibVlcViews()
        runCatching { libVlcPlayer?.stop() }
        runCatching { libVlcPlayer?.release() }
        libVlcPlayer = null
        runCatching { libVlc?.release() }
        libVlc = null
        runCatching { localAssetDescriptor?.close() }
        localAssetDescriptor = null
    }

    fun toggleFullscreen() {
        isFullscreen = !isFullscreen
    }
}
/**
 * Manages the ExoPlayer lifecycle and produces a [ViewerVideoState].
 * Applies [sessionPlayIntent] when creating and preparing new media items.
 */
@Composable
fun rememberViewerVideoState(
    uri: String,
    isVideo: Boolean,
    showControls: Boolean,
    mimeType: String? = null,
    sessionPlayIntent: Boolean = true,
    onPlayIntentChange: (Boolean) -> Unit = {}
): ViewerVideoState {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val player = remember(uri, isVideo, mimeType) {
        if (isVideo) {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 1000,
                    /* maxBufferMs = */ 3000,
                    /* bufferForPlaybackMs = */ 100,
                    /* bufferForPlaybackAfterRebufferMs = */ 250
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()

            val httpDataSourceFactory = OkHttpDataSource.Factory(OkHttpDownloader.client)
                .setUserAgent(OkHttpDownloader.DEFAULT_USER_AGENT)
            val upstreamDataSourceFactory = DefaultDataSource.Factory(context, httpDataSourceFactory)
            val mediaSourceFactory = DefaultMediaSourceFactory(context)
                .setDataSourceFactory(upstreamDataSourceFactory)

            val parsedUri = Uri.parse(uri)
            val sourceType = PlaybackSourceResolver.resolve(uri, mimeType)

            val mediaItem = ExoMediaItem.Builder()
                .setUri(parsedUri)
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
                .build().apply {
                    setMediaItem(mediaItem)
                    repeatMode = if (sourceType == PlaybackSourceType.PROGRESSIVE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                    prepare()
                    // Respect user's playback intent for this session:
                    playWhenReady = sessionPlayIntent
                }
        } else {
            null
        }
    }

    val state = remember(uri, isVideo) {
        ViewerVideoState(
            player = player,
            isVideo = isVideo,
            initialPlayIntent = sessionPlayIntent,
            onPlayIntentChange = onPlayIntentChange,
            appContext = context,
            mediaUri = uri
        )
    }

    // Attach ExoPlayer listener to current active player
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                state.isFirstFrameRendered = true
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                state.isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    state.durationMs = player?.duration?.takeIf { it > 0L } ?: 0L
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                state.tryStartLibVlcFallback(error)
            }
        }
        player?.addListener(listener)
        onDispose {
            player?.removeListener(listener)
            player?.stop()
            player?.release()
        }
    }

    // Release an alternate engine and any content descriptor with this viewer item.
    DisposableEffect(state) {
        onDispose { state.releaseLibVlc() }
    }

    // Pause the active engine when activity/lifecycle moves to background.
    DisposableEffect(lifecycleOwner, player, state.activeEngine) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                state.pauseForLifecycle()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Poll the active engine only while controls are visible.
    LaunchedEffect(player, uri, showControls, state.activeEngine) {
        if (!showControls) return@LaunchedEffect
        while (state.isPlayable && isActive) {
            state.refreshProgress()
            delay(250)
        }
    }

    return state
}

/**
 * AndroidView host for ExoPlayer rendering within the HorizontalPager.
 */
@Composable
fun VideoPlayerSurface(
    videoState: ViewerVideoState,
    modifier: Modifier = Modifier
) {
    if (!videoState.isVideo) return

    if (!videoState.isPlayable) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                color = Color.Black,
                contentColor = Color.White,
                modifier = Modifier.fillMaxSize()
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = videoState.playbackError ?: "Unable to play this media.",
                        modifier = Modifier.padding(24.dp),
                        color = Color.White
                    )
                }
            }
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
    val exoPlayer = videoState.player
    val vlcPlayer = videoState.libVlcPlayer
    // Fit the complete source frame in both fullscreen orientations; never crop video edges.
    val resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    val playerBackground = if (isFullscreen) {
        android.graphics.Color.BLACK
    } else {
        android.graphics.Color.TRANSPARENT
    }

    LaunchedEffect(videoState.gestureFeedbackText) {
        val message = videoState.gestureFeedbackText ?: return@LaunchedEffect
        delay(700L)
        if (videoState.gestureFeedbackText == message) {
            videoState.gestureFeedbackText = null
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        if (videoState.isUsingLibVlc) {
            val activeVlc = vlcPlayer
            if (activeVlc != null) {
                AndroidView(
                    factory = { ctx ->
                        VLCVideoLayout(ctx).apply {
                            videoState.attachLibVlcViews(this)
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(surfaceAlpha)
                )
                DisposableEffect(activeVlc) {
                    onDispose { videoState.detachLibVlcViews() }
                }
            }
        } else if (exoPlayer != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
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
                update = { pv ->
                    if (pv.player != exoPlayer) {
                        pv.player = exoPlayer
                    }
                    pv.useController = false
                    pv.setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    pv.resizeMode = resizeMode
                    pv.setShutterBackgroundColor(playerBackground)
                    pv.setBackgroundColor(playerBackground)
                }
            )
        }

        val feedback = if (videoState.isSpeedBoostActive) {
            "2× speed"
        } else {
            videoState.gestureFeedbackText
        }
        if (feedback != null) {
            Surface(
                color = Color.Black.copy(alpha = 0.58f),
                contentColor = Color.White,
                shape = RoundedCornerShape(18.dp),
                tonalElevation = 0.dp
            ) {
                Text(
                    text = feedback,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
            }
        }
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
    isFullscreenPortrait: Boolean,
    onToggleFullscreenOrientation: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!videoState.isVideo || !videoState.isPlayable) return

    val position = videoState.positionMs
    val duration = videoState.durationMs
    val isPlaying = videoState.isPlaying
    val isMuted = videoState.isMuted
    val isFullscreen = videoState.isFullscreen

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(26.dp),
        color = Color.Transparent,
        contentColor = Color.White,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Play / Pause button with generous touch target
            IconButton(
                onClick = { videoState.togglePlayPause() },
                modifier = Modifier.size(42.dp)
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause video" else "Play video",
                    tint = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp)
                )
            }

            // Current time with tabular figures
            Text(
                text = formatTime(position),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.SemiBold
                ),
                color = Color.White,
                maxLines = 1
            )

            // Flexible Seek Slider that shrinks before compressing timestamps or buttons
            Slider(
                value = position.toFloat().coerceAtMost(duration.coerceAtLeast(1L).toFloat()),
                onValueChange = { videoState.positionMs = it.toLong() },
                onValueChangeFinished = { videoState.seekTo(videoState.positionMs) },
                valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.38f)
                ),
                modifier = Modifier
                    .weight(1f, fill = true)
                    .padding(horizontal = 2.dp)
            )

            // Duration with tabular figures
            Text(
                text = formatTime(duration),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.SemiBold
                ),
                color = Color.White.copy(alpha = 0.82f),
                maxLines = 1
            )

            // Adjacent Mute and Fullscreen buttons with distinct touch targets
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Switch between portrait and landscape without leaving fullscreen.
                if (isFullscreen) {
                    IconButton(
                        onClick = onToggleFullscreenOrientation,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SwapVert,
                            contentDescription = if (isFullscreenPortrait) "Switch to landscape" else "Switch to portrait",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Mute toggle
                IconButton(
                    onClick = { videoState.toggleMute() },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = if (isMuted) "Unmute video" else "Mute video",
                        tint = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Fullscreen toggle
                IconButton(
                    onClick = { videoState.toggleFullscreen() },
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
        }
    }
}

private fun formatTime(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0L)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
