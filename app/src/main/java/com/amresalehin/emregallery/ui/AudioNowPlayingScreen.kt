package com.amresalehin.emregallery.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.MediaItem

/**
 * Dedicated listening UI shared by local audio files, video audio-only mode and the PiP window.
 * The supplied artwork model reuses the existing cached MediaStore video thumbnail.
 */
@Composable
fun AudioNowPlayingScreen(
    title: String,
    subtitle: String,
    artworkModel: Any?,
    playbackState: ViewerVideoState,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    showControls: Boolean = true,
    onToggleControls: () -> Unit = {},
    onReturnToVideo: (() -> Unit)? = null,
    onEnterPictureInPicture: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val seekTapSequence = remember { VideoSeekTapSequence() }

    if (compact) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xF0141414))
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AudioArtwork(
                artworkModel = artworkModel,
                title = title,
                modifier = Modifier.size(76.dp),
                compact = true
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "PLAYING AS AUDIO",
                    color = Color.White.copy(alpha = 0.62f),
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 1.2.sp,
                    maxLines = 1
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = { playbackState.togglePlayPause() },
                enabled = playbackState.isPlayable,
                modifier = Modifier
                    .size(48.dp)
                    .background(Color.White, CircleShape)
            ) {
                Icon(
                    imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (playbackState.isPlaying) "Pause audio" else "Play audio",
                    tint = Color(0xFF151515),
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        return
    }

    val topReservedSpace = if (playbackState.isFullscreen || !showControls) 20.dp else 120.dp
    val bottomReservedSpace = if (playbackState.isFullscreen || !showControls) 24.dp else 156.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(
                top = topReservedSpace,
                bottom = bottomReservedSpace
            )
    ) {
        // The content is centered only in the usable player area, not underneath
        // the top action strip or the gallery's fixed bottom action bar.
        val usableHeight = maxHeight.coerceAtLeast(1.dp)
        val artworkSide = minOf(
            maxWidth * 0.90f,
            300.dp,
            usableHeight * 0.44f
        ).coerceAtLeast(180.dp)

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .heightIn(max = usableHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (showControls) {
                Text(
                    text = "NOW PLAYING",
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 2.4.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            AudioArtwork(
                artworkModel = artworkModel,
                title = title,
                modifier = Modifier.size(artworkSide),
                compact = false,
                onTap = {
                    seekTapSequence.reset()
                    onToggleControls()
                },
                onDoubleTap = { direction ->
                    if (direction == 0) {
                        seekTapSequence.reset()
                        playbackState.togglePlayPause()
                    } else {
                        val now = SystemClock.uptimeMillis()
                        val feedbackAmount = seekTapSequence.addTap(direction, now)
                            ?: seekTapSequence.start(direction, now)
                        playbackState.seekBy(
                            deltaMs = direction.toLong() * 10_000L,
                            feedbackAmountMs = feedbackAmount
                        )
                    }
                }
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = title.ifBlank { "Untitled audio" },
                    color = colors.onBackground,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = subtitle,
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (showControls) {
                val duration = playbackState.durationMs.coerceAtLeast(0L)
                val seekRange = duration.coerceAtLeast(1L).toFloat()
                Slider(
                    value = playbackState.positionMs.coerceIn(0L, duration).toFloat(),
                    onValueChange = { playbackState.positionMs = it.toLong() },
                    onValueChangeFinished = { playbackState.seekTo(playbackState.positionMs) },
                    enabled = duration > 0L && playbackState.isPlayable,
                    valueRange = 0f..seekRange,
                    colors = SliderDefaults.colors(
                        thumbColor = colors.onSurface,
                        activeTrackColor = colors.onSurface,
                        inactiveTrackColor = colors.onSurface.copy(alpha = 0.20f),
                        disabledThumbColor = colors.onSurfaceVariant,
                        disabledActiveTrackColor = colors.onSurfaceVariant
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = formatAudioTime(playbackState.positionMs),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text(
                        text = if (duration > 0L) formatAudioTime(duration) else "--:--",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
    
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { playbackState.seekBy(-10_000L) },
                        enabled = playbackState.isPlayable,
                        modifier = Modifier.size(54.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Replay10,
                            contentDescription = "Rewind 10 seconds",
                            tint = colors.onSurface,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Spacer(Modifier.width(22.dp))
                    IconButton(
                        onClick = { playbackState.togglePlayPause() },
                        enabled = playbackState.isPlayable,
                        modifier = Modifier
                            .size(76.dp)
                            .background(colors.onSurface, CircleShape)
                    ) {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (playbackState.isPlaying) "Pause audio" else "Play audio",
                            tint = colors.surface,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                    Spacer(Modifier.width(22.dp))
                    IconButton(
                        onClick = { playbackState.seekBy(10_000L) },
                        enabled = playbackState.isPlayable,
                        modifier = Modifier.size(54.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Forward10,
                            contentDescription = "Forward 10 seconds",
                            tint = colors.onSurface,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
    
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { playbackState.toggleMute() },
                        enabled = playbackState.isPlayable,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (playbackState.isMuted) {
                                Icons.AutoMirrored.Filled.VolumeOff
                            } else {
                                Icons.AutoMirrored.Filled.VolumeUp
                            },
                            contentDescription = if (playbackState.isMuted) "Unmute audio" else "Mute audio",
                            tint = colors.onSurfaceVariant
                        )
                    }
                    if (onReturnToVideo != null) {
                        OutlinedButton(
                            onClick = onReturnToVideo,
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = colors.onSurface
                            ),
                            shape = RoundedCornerShape(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Videocam,
                                contentDescription = "Play as video",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Play as video")
                        }
                    }
                    if (onEnterPictureInPicture != null) {
                        IconButton(
                            onClick = onEnterPictureInPicture,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PictureInPictureAlt,
                                contentDescription = "Enter picture-in-picture",
                                tint = colors.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { playbackState.toggleFullscreen() },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (playbackState.isFullscreen) {
                                Icons.Default.FullscreenExit
                            } else {
                                Icons.Default.Fullscreen
                            },
                            contentDescription = if (playbackState.isFullscreen) {
                                "Exit fullscreen"
                            } else {
                                "Enter fullscreen"
                            },
                            tint = colors.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioArtwork(
    artworkModel: Any?,
    title: String,
    modifier: Modifier = Modifier,
    compact: Boolean,
    onTap: (() -> Unit)? = null,
    onDoubleTap: ((Int) -> Unit)? = null
) {
    var artworkFailed by remember(artworkModel) { mutableStateOf(artworkModel == null) }
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnDoubleTap by rememberUpdatedState(onDoubleTap)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(if (compact) 14.dp else 28.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF34343A), Color(0xFF17171B), Color(0xFF29292E))
                )
            )
            .then(
                if (onTap != null && onDoubleTap != null) {
                    Modifier.pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { currentOnTap?.invoke() },
                            onDoubleTap = { position ->
                                val direction = when {
                                    position.x < size.width * 0.34f -> -1
                                    position.x > size.width * 0.66f -> 1
                                    else -> 0
                                }
                                currentOnDoubleTap?.invoke(direction)
                            }
                        )
                    }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Audiotrack,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.55f),
            modifier = Modifier.size(if (compact) 32.dp else 76.dp)
        )
        if (artworkModel != null && !artworkFailed) {
            AsyncImage(
                model = artworkModel,
                contentDescription = "$title artwork",
                // Keep the cached poster inside the artwork card instead of stretching
                // it edge-to-edge. Fit preserves the original frame's full composition.
                contentScale = ContentScale.Fit,
                onError = { artworkFailed = true },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(if (compact) 0.dp else 14.dp)
                    .clip(RoundedCornerShape(if (compact) 12.dp else 20.dp))
            )
        }
    }
}

internal fun audioMediaSubtitle(item: MediaItem, isVideo: Boolean): String {
    val extension = item.name.substringAfterLast('.', "")
        .takeIf { it.isNotBlank() && it.length <= 8 }
        ?.uppercase()
    val mimeLabel = item.mimeType
        ?.substringAfter('/', "")
        ?.takeIf { it.isNotBlank() }
        ?.uppercase()
    val format = extension ?: mimeLabel ?: if (isVideo) "VIDEO" else "AUDIO"
    val size = when {
        item.sizeBytes <= 0L -> null
        item.sizeBytes < 1_000_000L -> "${(item.sizeBytes / 1_000L).coerceAtLeast(1L)} KB"
        item.sizeBytes < 1_000_000_000L -> String.format("%.1f MB", item.sizeBytes / 1_000_000.0)
        else -> String.format("%.1f GB", item.sizeBytes / 1_000_000_000.0)
    }
    return (listOf(if (isVideo) "Audio from video" else "Audio", format, size)
        .filterNotNull())
        .joinToString(" · ")
}

private fun formatAudioTime(millis: Long): String {
    val seconds = (millis.coerceAtLeast(0L) / 1_000L)
    val minutes = seconds / 60L
    val remainder = seconds % 60L
    val hours = minutes / 60L
    return if (hours > 0L) {
        "$hours:${(minutes % 60L).toString().padStart(2, '0')}:${remainder.toString().padStart(2, '0')}"
    } else {
        "$minutes:${remainder.toString().padStart(2, '0')}"
    }
}
