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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreVert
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

enum class PlaybackEnginePreference { AUTOMATIC, MEDIA3_ONLY, VLC }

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
 * Unified playback state shared by Media3 and LibVLC.
 *
 * Local/offline media starts in LibVLC. Network sources use Media3 where its
 * source modules are available and fall back to LibVLC for eligible failures.
 */
@Stable
class ViewerVideoState(
    val player: ExoPlayer?,
    val isVideo: Boolean,
    initialPlayIntent: Boolean,
    private val onPlayIntentChange: (Boolean) -> Unit,
    private val appContext: Context? = null,
    private val mediaUri: String = "",
    initialEngine: PlaybackEngine = PlaybackEngine.MEDIA3
) {
    var isFirstFrameRendered by mutableStateOf(false)
    var isPlaying by mutableStateOf(if (isVideo && player != null) initialPlayIntent else false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var isMuted by mutableStateOf(false)
    var isFullscreen by mutableStateOf(false)
    var isSpeedBoostActive by mutableStateOf(false)
    var gestureFeedbackText by mutableStateOf<String?>(null)
    var isPreparing by mutableStateOf(initialEngine == PlaybackEngine.LIBVLC)
        private set
    var activeEngine by mutableStateOf(initialEngine)
        private set
    var enginePreference by mutableStateOf(PlaybackEnginePreference.AUTOMATIC)
        private set
    var decoderPreference by mutableStateOf(PlaybackDecoderPreference.AUTOMATIC)
        private set
    var playbackError by mutableStateOf<String?>(null)
        private set
    var libVlcPlayer: VlcMediaPlayer? by mutableStateOf(null)
        private set
    var audioTrackOptions by mutableStateOf<List<PlaybackTrackOption>>(emptyList())
        private set
    var subtitleTrackOptions by mutableStateOf<List<PlaybackTrackOption>>(emptyList())
        private set

    private var libVlc: LibVLC? = null
    private var localAssetDescriptor: AssetFileDescriptor? = null
    private var libVlcViewsAttached = false
    private var libVlcPlaybackStarted = false
    private var fallbackAttempted = false
    private var softwareFallbackAttempted = false
    private var alternateDemuxAttempted = false
    private var forceAvFormatDemux = false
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
        isPlaying = false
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
     * Change engines without losing the current position or the user's Play/Pause intent.
     * AUTOMATIC uses Media3 first and permits the guarded LibVLC fallback.
     */
    fun selectEnginePreference(preference: PlaybackEnginePreference) {
        if (playbackError == null && enginePreference == preference &&
            ((preference == PlaybackEnginePreference.VLC && isUsingLibVlc) ||
                (preference != PlaybackEnginePreference.VLC && !isUsingLibVlc))
        ) return

        enginePreference = preference
        when (preference) {
            PlaybackEnginePreference.VLC -> startLibVlcPlayback(null)
            PlaybackEnginePreference.MEDIA3_ONLY -> {
                fallbackAttempted = true
                activateMedia3()
            }
            PlaybackEnginePreference.AUTOMATIC -> {
                fallbackAttempted = false
                if (PlaybackSourceResolver.prefersLibVlc(mediaUri)) {
                    startLibVlcPlayback(null)
                } else {
                    activateMedia3()
                }
            }
        }
    }

    private fun activateMedia3() {
        val exo = player
        if (exo == null) {
            isPreparing = false
            playbackError = "Media3 is unavailable for this item."
            return
        }
        isPreparing = true
        val targetPosition = currentPositionMs()
        runCatching {
            libVlcPlayer?.pause()
            if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
            exo.seekTo(targetPosition)
            exo.volume = if (isMuted) 0f else 1f
            exo.playWhenReady = playIntent
            if (playIntent) exo.play() else exo.pause()
            activeEngine = PlaybackEngine.MEDIA3
            playbackError = null
            isFirstFrameRendered = false
            positionMs = targetPosition
            isPlaying = playIntent
            refreshTrackOptions()
        }.onFailure {
            isPreparing = false
            playbackError = "Media3 could not restart this item."
        }
    }

    /**
     * Initializes LibVLC either by explicit user choice or as the automatic fallback.
     * Cookie values are sourced from the same session cookie jar used by Media3 and Eye's
     * browser/downloader; no unrelated host cookies are copied to the media request.
     */
    private fun startLibVlcPlayback(error: PlaybackException?): Boolean {
        if (error != null) {
            if (enginePreference != PlaybackEnginePreference.AUTOMATIC || fallbackAttempted) return false
            if (!PlaybackSourceResolver.shouldAttemptLibVlcFallback(error.errorCode, mediaUri)) {
                isPreparing = false
                playbackError = "Media3 cannot play this media (error ${error.errorCode})."
                return false
            }
            fallbackAttempted = true
        }

        val context = appContext?.applicationContext
        if (context == null) {
            isPreparing = false
            playbackError = "LibVLC is unavailable on this device."
            return false
        }

        isPreparing = true
        val targetPosition = currentPositionMs()
        // Swap the surface to the VLC loading state immediately. This also prevents
        // a failed Media3 frame from remaining visible while the native engine starts.
        activeEngine = PlaybackEngine.LIBVLC
        player?.pause()

        // Reuse an already-created LibVLC instance when the user switches back to it.
        val existingPlayer = libVlcPlayer
        if (existingPlayer != null && playbackError == null) {
            runCatching {
                existingPlayer.setTime(targetPosition)
                existingPlayer.setVolume(if (isMuted) 0 else 100)
                activeEngine = PlaybackEngine.LIBVLC
                playbackError = null
                isPreparing = false
                isFirstFrameRendered = false
                positionMs = targetPosition
                if (playIntent) existingPlayer.play() else existingPlayer.pause()
                refreshTrackOptions()
            }.onFailure {
                isPreparing = false
                playbackError = "LibVLC could not resume this item."
                return false
            }
            return true
        }

        // A decoder failure can leave the old VLC player allocated. Release it before
        // constructing a clean instance so retrying never stacks native player instances.
        if (existingPlayer != null) releaseLibVlc()

        var descriptor: AssetFileDescriptor? = null
        var instance: LibVLC? = null
        var fallbackPlayer: VlcMediaPlayer? = null

        return try {
            fallbackStartPositionMs = targetPosition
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
                            isPreparing = false
                            playbackError = null
                            isPlaying = true
                            if (fallbackStartPositionMs > 0L) {
                                vlcPlayer.setTime(fallbackStartPositionMs)
                                fallbackStartPositionMs = 0L
                            }
                            if (!playIntent) vlcPlayer.pause()
                            if (!isVideo) isFirstFrameRendered = true
                            refreshTrackOptions()
                        }
                        VlcMediaPlayer.Event.Paused,
                        VlcMediaPlayer.Event.Stopped,
                        VlcMediaPlayer.Event.EndReached -> isPlaying = false
                        VlcMediaPlayer.Event.TimeChanged ->
                            positionMs = event.timeChanged.coerceAtLeast(0L)
                        VlcMediaPlayer.Event.LengthChanged ->
                            durationMs = event.lengthChanged.coerceAtLeast(0L)
                        VlcMediaPlayer.Event.Vout ->
                            if (event.voutCount > 0) {
                                isPreparing = false
                                isFirstFrameRendered = true
                            }
                        VlcMediaPlayer.Event.ESAdded,
                        VlcMediaPlayer.Event.ESDeleted,
                        VlcMediaPlayer.Event.ESSelected -> refreshTrackOptions()
                        VlcMediaPlayer.Event.EncounteredError -> {
                            isPlaying = false
                            if (!recoverLibVlcPlayback()) {
                                isPreparing = false
                                if (playbackError == null) {
                                    playbackError = "LibVLC could not decode this file, even after compatibility retries."
                                }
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
                VlcMedia(vlcInstance, parsedUri)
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
                if (PlaybackSourceResolver.isLocalMediaUri(mediaUri)) {
                    media.addOption(":file-caching=1000")
                }
                if (forceAvFormatDemux) {
                    media.addOption(":demux=avformat")
                }
                media.addOption(":http-user-agent=${OkHttpDownloader.DEFAULT_USER_AGENT}")
                media.addOption(":network-caching=1000")
                media.addOption(":http-forward-cookies")
                val cookies = runCatching {
                    OkHttpDownloader.sharedCookieJar.getCookieString(mediaUri)
                }.getOrDefault("")
                if (cookies.isNotBlank()) media.addOption(":http-cookie=$cookies")
                vlcPlayer.media = media
            } finally {
                media.release()
            }

            localAssetDescriptor = descriptor
            libVlc = vlcInstance
            libVlcPlayer = vlcPlayer
            activeEngine = PlaybackEngine.LIBVLC
            playbackError = null
            isFirstFrameRendered = false
            isPlaying = false
            positionMs = targetPosition
            true
        } catch (_: Throwable) {
            runCatching { fallbackPlayer?.stop() }
            runCatching { fallbackPlayer?.release() }
            runCatching { instance?.release() }
            runCatching { descriptor?.close() }
            isPreparing = false
            playbackError = "LibVLC could not initialise a decoder for this file."
            false
        }
    }

    /**
     * On a local file, retry a decoder failure once with software decoding, then
     * once with VLC's FFmpeg/avformat demuxer. This is best-effort salvage for
     * damaged headers, unusual containers and files with incomplete indexes.
     */
    private fun recoverLibVlcPlayback(): Boolean {
        if (!softwareFallbackAttempted && decoderPreference != PlaybackDecoderPreference.SOFTWARE) {
            softwareFallbackAttempted = true
            decoderPreference = PlaybackDecoderPreference.SOFTWARE
            playbackError = "Retrying with software decoding…"
            isPreparing = true
            return startLibVlcPlayback(null)
        }

        if (PlaybackSourceResolver.isLocalMediaUri(mediaUri) && !alternateDemuxAttempted) {
            alternateDemuxAttempted = true
            forceAvFormatDemux = true
            playbackError = "Retrying with an alternate container parser…"
            isPreparing = true
            return startLibVlcPlayback(null)
        }

        return false
    }

    fun selectDecoderPreference(preference: PlaybackDecoderPreference) {
        if (decoderPreference == preference && isUsingLibVlc && playbackError == null) return
        decoderPreference = preference
        softwareFallbackAttempted = preference == PlaybackDecoderPreference.SOFTWARE
        alternateDemuxAttempted = false
        forceAvFormatDemux = false
        enginePreference = PlaybackEnginePreference.VLC
        playbackError = when (preference) {
            PlaybackDecoderPreference.AUTOMATIC -> "Switching to automatic decoding…"
            PlaybackDecoderPreference.HARDWARE -> "Switching to hardware decoding…"
            PlaybackDecoderPreference.SOFTWARE -> "Switching to software decoding…"
        }
        isPreparing = true
        startLibVlcPlayback(null)
    }

    /** Starts the protocol-preferred VLC engine while keeping the user in Automatic mode. */
    fun startWithPreferredLibVlc() {
        startLibVlcPlayback(null)
    }

    /** Media3 invokes this only for recoverable parser/demuxer/decoder failures. */
    fun tryStartLibVlcFallback(error: PlaybackException): Boolean =
        startLibVlcPlayback(error)

    fun refreshTrackOptions() {
        val vlc = libVlcPlayer
        if (isUsingLibVlc && vlc != null) {
            val audioTracks = runCatching { vlc.getAudioTracks()?.toList().orEmpty() }
                .getOrDefault(emptyList())
            val subtitleTracks = runCatching { vlc.getSpuTracks()?.toList().orEmpty() }
                .getOrDefault(emptyList())

            audioTrackOptions = buildList {
                add(PlaybackTrackOption("audio-off", "Off", vlc.getAudioTrack() == -1, vlcTrackId = -1, isOff = true))
                audioTracks.filter { it.id != -1 }.forEachIndexed { index, track ->
                    add(
                        PlaybackTrackOption(
                            key = "vlc-audio-${track.id}",
                            label = track.name?.takeIf { it.isNotBlank() } ?: "Audio ${index + 1}",
                            selected = track.id == vlc.getAudioTrack(),
                            vlcTrackId = track.id
                        )
                    )
                }
            }
            subtitleTrackOptions = buildList {
                add(PlaybackTrackOption("subtitle-off", "Off", vlc.getSpuTrack() == -1, vlcTrackId = -1, isOff = true))
                subtitleTracks.filter { it.id != -1 }.forEachIndexed { index, track ->
                    add(
                        PlaybackTrackOption(
                            key = "vlc-subtitle-${track.id}",
                            label = track.name?.takeIf { it.isNotBlank() } ?: "Subtitle ${index + 1}",
                            selected = track.id == vlc.getSpuTrack(),
                            vlcTrackId = track.id
                        )
                    )
                }
            }
            return
        }

        audioTrackOptions = buildMedia3TrackOptions(androidx.media3.common.C.TRACK_TYPE_AUDIO, PlaybackTrackType.AUDIO)
        subtitleTrackOptions = buildMedia3TrackOptions(androidx.media3.common.C.TRACK_TYPE_TEXT, PlaybackTrackType.SUBTITLE)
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

        val selectedTrack = options.any { it.selected }
        val offLabel = "Off"
        return buildList {
            add(
                PlaybackTrackOption(
                    key = "media3-${optionType.name.lowercase()}-off",
                    label = offLabel,
                    selected = !selectedTrack,
                    isOff = true
                )
            )
            addAll(options)
        }
    }

    fun selectTrack(type: PlaybackTrackType, option: PlaybackTrackOption) {
        if (isUsingLibVlc) {
            val vlc = libVlcPlayer ?: return
            val trackId = option.vlcTrackId ?: -1
            if (type == PlaybackTrackType.AUDIO) vlc.setAudioTrack(trackId)
            else vlc.setSpuTrack(trackId)
        } else {
            val exo = player ?: return
            val mediaTrackType = if (type == PlaybackTrackType.AUDIO) {
                androidx.media3.common.C.TRACK_TYPE_AUDIO
            } else {
                androidx.media3.common.C.TRACK_TYPE_TEXT
            }
            val builder = exo.trackSelectionParameters.buildUpon()
            val group = option.mediaTrackGroup
            if (group == null) {
                builder.setTrackTypeDisabled(mediaTrackType, true)
            } else {
                builder
                    .setTrackTypeDisabled(mediaTrackType, false)
                    .setOverrideForType(
                        androidx.media3.common.TrackSelectionOverride(group, listOf(option.mediaTrackIndex))
                    )
            }
            exo.trackSelectionParameters = builder.build()
        }
        refreshTrackOptions()
    }

    fun attachLibVlcViews(layout: VLCVideoLayout) {
        val vlc = libVlcPlayer ?: return
        if (!libVlcViewsAttached) {
            vlc.attachViews(layout, null, true, true)
            libVlcViewsAttached = true
        }
        if (!libVlcPlaybackStarted) libVlcPlaybackStarted = true
        if (playIntent) vlc.play() else vlc.pause()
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
        libVlcPlaybackStarted = false
    }

    fun markMedia3Ready() {
        isPreparing = false
        playbackError = null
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
    val prefersLibVlc = remember(uri) { PlaybackSourceResolver.prefersLibVlc(uri) }

    val player = remember(uri, isVideo, mimeType, prefersLibVlc) {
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
                    if (!prefersLibVlc) {
                        prepare()
                        // Respect user's playback intent for this session:
                        playWhenReady = sessionPlayIntent
                    } else {
                        // Keep the alternate engine available without opening a second
                        // decoder or reading the local file during VLC-first playback.
                        playWhenReady = false
                    }
                }
        } else {
            null
        }
    }

    val state = remember(uri, isVideo, player, prefersLibVlc) {
        ViewerVideoState(
            player = player,
            isVideo = isVideo,
            initialPlayIntent = sessionPlayIntent,
            onPlayIntentChange = onPlayIntentChange,
            appContext = context,
            mediaUri = uri,
            initialEngine = if (prefersLibVlc) PlaybackEngine.LIBVLC else PlaybackEngine.MEDIA3
        )
    }

    // Some network schemes (for example RTMP, RTSP and SMB) have no Media3 module
    // in this build. Start them directly in LibVLC rather than creating a doomed
    // Media3 player and waiting for a parser error.
    LaunchedEffect(state, uri, prefersLibVlc) {
        if (prefersLibVlc) {
            state.startWithPreferredLibVlc()
        }
    }

    // Attach ExoPlayer listener to current active player
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                state.isFirstFrameRendered = true
                state.markMedia3Ready()
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                state.isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    state.durationMs = player?.duration?.takeIf { it > 0L } ?: 0L
                    state.markMedia3Ready()
                    state.refreshTrackOptions()
                }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                state.refreshTrackOptions()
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
    LaunchedEffect(player, uri, showControls, state.activeEngine, state.isPlayable) {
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
                    if (videoState.isPreparing) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            CircularProgressIndicator(color = Color.White)
                            Text(
                                text = videoState.playbackError ?: "Preparing VLC decoder…",
                                modifier = Modifier.padding(horizontal = 24.dp),
                                color = Color.White
                            )
                        }
                    } else {
                        Text(
                            text = videoState.playbackError ?: "Unable to play this media.",
                            modifier = Modifier.padding(24.dp),
                            color = Color.White
                        )
                    }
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
        } else {
            val feedback = videoState.gestureFeedbackText
            when (feedback) {
                "−10s", "+10s" -> {
                    // Anchor seek feedback to the side that was double-tapped so
                    // the center of the video remains clear.
                    val isRewind = feedback == "−10s"
                    Surface(
                        modifier = Modifier
                            .align(if (isRewind) Alignment.CenterStart else Alignment.CenterEnd)
                            .padding(
                                start = if (isRewind) 24.dp else 0.dp,
                                end = if (isRewind) 0.dp else 24.dp
                            )
                            .size(64.dp),
                        color = Color.Black.copy(alpha = 0.52f),
                        contentColor = Color.White,
                        shape = RoundedCornerShape(50),
                        tonalElevation = 0.dp
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = if (isRewind) "↶" else "↷",
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White
                            )
                            Text(
                                text = "10s",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = Color.White
                            )
                        }
                    }
                }
                null -> Unit
                else -> {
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
    if (!videoState.isVideo) return

    var menuExpanded by remember { mutableStateOf(false) }
    var trackDialog by remember { mutableStateOf<PlaybackTrackType?>(null) }

    val position = videoState.positionMs
    val duration = videoState.durationMs.coerceAtLeast(1L)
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
            if (videoState.isPlayable) {
                IconButton(
                    onClick = { videoState.togglePlayPause() },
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
                    color = Color.White,
                    maxLines = 1
                )

                Slider(
                    value = position.toFloat().coerceAtMost(duration.toFloat()),
                    onValueChange = { videoState.positionMs = it.toLong() },
                    onValueChangeFinished = { videoState.seekTo(videoState.positionMs) },
                    valueRange = 0f..duration.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.38f)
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
                    color = Color.White.copy(alpha = 0.82f),
                    maxLines = 1
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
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

                    IconButton(
                        onClick = { videoState.toggleMute() },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isMuted) "Unmute media" else "Mute media",
                            tint = if (isFullscreen) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }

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
            } else {
                Text(
                    text = if (videoState.isPreparing) "Preparing player…" else "Playback unavailable · choose another engine",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f)
                )
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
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
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (videoState.enginePreference == PlaybackEnginePreference.AUTOMATIC) {
                                    "✓  Automatic player"
                                } else "Automatic player"
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            videoState.selectEnginePreference(PlaybackEnginePreference.AUTOMATIC)
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (videoState.enginePreference == PlaybackEnginePreference.VLC) {
                                    "✓  VLC engine"
                                } else "VLC engine"
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            videoState.selectEnginePreference(PlaybackEnginePreference.VLC)
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (videoState.enginePreference == PlaybackEnginePreference.MEDIA3_ONLY) {
                                    "✓  Media3 only"
                                } else "Media3 only"
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            videoState.selectEnginePreference(PlaybackEnginePreference.MEDIA3_ONLY)
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (videoState.decoderPreference == PlaybackDecoderPreference.AUTOMATIC) {
                                    "✓  Automatic decoding"
                                } else "Automatic decoding"
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            videoState.selectDecoderPreference(PlaybackDecoderPreference.AUTOMATIC)
                        }
                    )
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

private fun formatTime(millis: Long): String {
    val totalSeconds = (millis / 1000).coerceAtLeast(0L)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "$minutes:${seconds.toString().padStart(2, '0')}"
}
