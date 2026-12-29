package com.amresalehin.emre.bookmarks

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.util.Locale
import kotlin.math.roundToInt

internal fun resolveReaderPalette(
    theme: ReaderThemeOption,
    defaultScheme: ColorScheme
): ReaderPalette = when (theme) {
    ReaderThemeOption.LIGHT -> ReaderPalette(
        background = Color(0xFFFFFFFF),
        surface = Color(0xFFF6F6F6),
        onBackground = Color(0xFF141414),
        secondaryText = Color(0xFF5E5E5E),
        codeBg = Color(0xFFF0F0F0),
        divider = Color(0xFFE0E0E0)
    )
    ReaderThemeOption.SEPIA -> ReaderPalette(
        background = Color(0xFFF5F4F0),
        surface = Color(0xFFECEAE3),
        onBackground = Color(0xFF1F1F1C),
        secondaryText = Color(0xFF63625C),
        codeBg = Color(0xFFEAE8E1),
        divider = Color(0xFFDCD9D0)
    )
    ReaderThemeOption.DARK -> ReaderPalette(
        background = Color(0xFF000000),
        surface = Color(0xFF141414),
        onBackground = Color(0xFFEDEDED),
        secondaryText = Color(0xFF9E9E9E),
        codeBg = Color(0xFF1A1A1A),
        divider = Color(0xFF2C2C2C)
    )
    ReaderThemeOption.SYSTEM -> ReaderPalette(
        background = defaultScheme.background,
        surface = defaultScheme.surfaceContainerHigh,
        onBackground = defaultScheme.onBackground,
        secondaryText = defaultScheme.onSurfaceVariant,
        codeBg = defaultScheme.surfaceContainer,
        divider = defaultScheme.outlineVariant.copy(alpha = 0.35f)
    )
}

@Composable
internal fun ReaderTopBar(
    clip: WebClipRecord,
    palette: ReaderPalette,
    liveProgress: Float,
    isEmbeddedInSheet: Boolean,
    headerDragModifier: Modifier,
    isSpeaking: Boolean,
    speechRate: Float,
    onCollapseToStack: (() -> Unit)?,
    onDismiss: () -> Unit,
    onCycleSpeechRate: () -> Unit,
    onToggleTts: () -> Unit,
    onOpenTypography: () -> Unit,
    onOpenMore: () -> Unit
) {
    if (isEmbeddedInSheet && onCollapseToStack != null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(headerDragModifier)
                .clickable { onCollapseToStack() }
                .padding(top = 8.dp, bottom = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(palette.secondaryText.copy(alpha = 0.35f))
            )
        }
    }

    // Floating Pill Top Reader Bar
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.divider),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .height(52.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { onCollapseToStack?.invoke() ?: onDismiss() },
                modifier = Modifier.size(38.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = palette.onBackground,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .then(headerDragModifier)
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = clip.siteName ?: clip.domain,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.onBackground,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = "${clip.readingMinutes} min • ${(liveProgress * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.secondaryText,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            if (isSpeaking) {
                Surface(
                    shape = CircleShape,
                    color = palette.background,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onCycleSpeechRate)
                ) {
                    Text(
                        text = "${speechRate}x",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onBackground,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            IconButton(
                onClick = onToggleTts,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = if (isSpeaking) Icons.Filled.Stop else Icons.Outlined.VolumeUp,
                    contentDescription = if (isSpeaking) "Stop listening" else "Listen (TTS)",
                    tint = palette.onBackground,
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(
                onClick = onOpenTypography,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.TextFields,
                    contentDescription = "Typography & theme",
                    tint = palette.onBackground,
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(
                onClick = onOpenMore,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.MoreVert,
                    contentDescription = "More actions",
                    tint = palette.onBackground,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }

    // Hairline Monochrome Reading Progress
    LinearProgressIndicator(
        progress = { liveProgress },
        modifier = Modifier
            .fillMaxWidth()
            .height(1.5.dp),
        color = palette.onBackground,
        trackColor = palette.divider
    )
}

@Composable
internal fun ReaderArticleHeader(
    context: Context,
    clip: WebClipRecord,
    liveThumbnailUrl: String?,
    blocks: List<MdBlock>,
    readerVisualMediaCount: Int,
    palette: ReaderPalette,
    bodyFontFamily: FontFamily,
    onOpenImage: (String, String?) -> Unit,
    onTagClick: ((String) -> Unit)?,
    onDismiss: () -> Unit
) {
    val firstBodyImageSrc = (blocks.firstOrNull() as? MdBlock.Image)?.source
    val showHeroThumb = !liveThumbnailUrl.isNullOrBlank() &&
        liveThumbnailUrl.trim() != firstBodyImageSrc?.trim()
    if (showHeroThumb && liveThumbnailUrl != null) {
        val heroSrc = liveThumbnailUrl
        var heroFailed by remember(heroSrc) { mutableStateOf(false) }
        if (!heroFailed) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.surface)
                    .clickable { onOpenImage(heroSrc, clip.url) },
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = buildReaderImageRequest(context, heroSrc, clip.url),
                    contentDescription = clip.title,
                    contentScale = ContentScale.Fit,
                    onError = { heroFailed = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 320.dp)
                )
                if (readerVisualMediaCount > 1) {
                    Surface(
                        shape = CircleShape,
                        color = palette.onBackground.copy(alpha = 0.78f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                    ) {
                        Text(
                            text = "1 / $readerVisualMediaCount",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.background,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }

    val metaParts = buildList {
        add(clip.domain)
        add("${clip.readingMinutes} min read")
        clip.publishedIso?.take(10)?.takeIf { it.length == 10 }?.let { add(it) }
    }
    Text(
        text = metaParts.joinToString(" • "),
        style = MaterialTheme.typography.labelMedium,
        color = palette.secondaryText,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
    )

    Text(
        text = clip.title,
        style = MaterialTheme.typography.headlineSmall.copy(
            fontFamily = bodyFontFamily,
            fontWeight = FontWeight.Bold,
            lineHeight = 31.sp
        ),
        color = palette.onBackground
    )

    if (!clip.author.isNullOrBlank()) {
        Text(
            text = "By ${clip.author}",
            style = MaterialTheme.typography.bodySmall,
            color = palette.secondaryText
        )
    }

    if (!clip.summary.isNullOrBlank()) {
        val isFallbackNotice = clip.summary.startsWith("Preview unavailable.") ||
            clip.summary == "Fetching article in background…" ||
            clip.clipStatus.equals("failed", ignoreCase = true) ||
            clip.clipStatus.equals("partial", ignoreCase = true)
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, palette.divider),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = clip.summary,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = bodyFontFamily,
                    lineHeight = 22.sp
                ),
                color = palette.onBackground,
                textAlign = if (isFallbackNotice) TextAlign.Center else TextAlign.Start,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            )
        }
    }

    if (clip.tags.isNotEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val aiTagSet = clip.aiTags.map { it.lowercase(Locale.ROOT) }.toSet()
            clip.tags.forEach { tag ->
                val isAiTag = tag.lowercase(Locale.ROOT) in aiTagSet
                Text(
                    text = if (isAiTag) "✦ $tag" else tag,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.secondaryText,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            onTagClick?.invoke(tag)
                            if (onTagClick != null) onDismiss()
                        }
                        .padding(vertical = 2.dp)
                )
            }
        }
    }

    HorizontalDivider(color = palette.divider)
}
