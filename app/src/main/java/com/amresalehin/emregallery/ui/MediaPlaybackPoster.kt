package com.amresalehin.emregallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/**
 * Artwork/poster used by the shared media player when no video surface is attached.
 * The image is inset inside a rounded card instead of replacing the player canvas.
 */
@Composable
fun MediaPlaybackPoster(
    artworkModel: Any?,
    title: String,
    isVideo: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        val cardWidth = if (compact) maxWidth * 0.92f else minOf(maxWidth * 0.82f, 340.dp)
        val cardHeight = if (compact) maxHeight * 0.88f else minOf(cardWidth, maxHeight * 0.55f)

        Box(
            modifier = Modifier
                .size(width = cardWidth, height = cardHeight)
                .clip(RoundedCornerShape(if (compact) 16.dp else 28.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF34343A), Color(0xFF17171B), Color(0xFF29292E))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            if (artworkModel != null) {
                AsyncImage(
                    model = artworkModel,
                    contentDescription = if (isVideo) "$title video thumbnail" else "$title artwork",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(if (compact) 4.dp else 14.dp)
                        .clip(RoundedCornerShape(if (compact) 12.dp else 20.dp))
                )
            } else {
                Icon(
                    imageVector = if (isVideo) Icons.Default.Videocam else Icons.Default.Audiotrack,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(if (compact) 32.dp else 76.dp)
                )
            }
        }
    }
}
