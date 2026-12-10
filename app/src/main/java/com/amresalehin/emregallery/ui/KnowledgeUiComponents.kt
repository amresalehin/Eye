package com.amresalehin.emregallery.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.knowledge.KnowledgeEdge
import com.amresalehin.emregallery.knowledge.KnowledgeEvolutionEvent
import com.amresalehin.emregallery.knowledge.KnowledgeEvolutionType
import com.amresalehin.emregallery.knowledge.KnowledgeInsight
import com.amresalehin.emregallery.knowledge.KnowledgeInsightCategory
import com.amresalehin.emregallery.knowledge.KnowledgeMemoryDynamics
import com.amresalehin.emregallery.knowledge.KnowledgeNode
import com.amresalehin.emregallery.knowledge.KnowledgeNodeType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KnowledgeOverviewEntryCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun KnowledgeConstellationEntryCard(
    nodeCount: Int,
    edgeCount: Int,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onClick: () -> Unit
) {
    KnowledgeOverviewEntryCard(
        icon = Icons.Default.AutoAwesome,
        title = "Constellation",
        subtitle = if (nodeCount > 0) "$nodeCount nodes · $edgeCount links" else "Empty",
        cardBackground = cardBackground,
        cardBorder = cardBorder,
        onClick = onClick,
        modifier = Modifier.testTag("knowledge_constellation_entry_card")
    )
}


@Composable
internal fun KnowledgeNodeRowCard(
    node: KnowledgeNode,
    subtitleOverride: String?,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onClick: () -> Unit
) {
    val salience = remember(node) { KnowledgeMemoryDynamics.normalizedSalience(node.effectiveActivation()) }
    val dateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.US) }
    val subtitle = subtitleOverride ?: buildString {
        append(node.type.displayLabel)
        append(" · ")
        append("${node.evidenceCount} ${if (node.evidenceCount == 1) "memory" else "memories"}")
        if (node.lastSeenMillis > 0L) {
            append(" · ")
            append(dateFmt.format(Date(node.lastSeenMillis)))
        }
    }

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = iconForNodeType(node.type),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = node.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (node.summary.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = node.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { salience },
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .height(3.dp)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun SynthesizePillButton(
    isSynthesizing: Boolean,
    cardBorder: BorderStroke,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = !isSynthesizing,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = cardBorder
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSynthesizing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp
                )
            } else {
                Icon(
                    Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(Modifier.width(5.dp))
            Text(
                text = if (isSynthesizing) "Synthesizing…" else "Synthesize",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

internal fun sectionTitleForInsightCategory(category: KnowledgeInsightCategory): String = when (category) {
    KnowledgeInsightCategory.THEME -> "Clusters"
    KnowledgeInsightCategory.CHAPTER -> "Chapters"
    KnowledgeInsightCategory.CONNECTION -> "Connections"
    KnowledgeInsightCategory.TREND -> "Trends"
    KnowledgeInsightCategory.AI_SYNTHESIS -> "Synthesis"
    KnowledgeInsightCategory.NOTE -> "Notes"
}

internal fun sectionIconForInsightCategory(category: KnowledgeInsightCategory): ImageVector = when (category) {
    KnowledgeInsightCategory.THEME -> Icons.Default.GridView
    KnowledgeInsightCategory.CHAPTER -> Icons.Default.CalendarMonth
    KnowledgeInsightCategory.CONNECTION -> Icons.Default.Explore
    KnowledgeInsightCategory.TREND -> Icons.Default.Bolt
    KnowledgeInsightCategory.AI_SYNTHESIS -> Icons.Default.AutoAwesome
    KnowledgeInsightCategory.NOTE -> Icons.Default.Notes
}

@Composable
internal fun KnowledgeDetailFloatingTopBar(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onBack,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.height(44.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 16.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (trailing != null) {
            trailing()
        } else {
            Spacer(Modifier.size(44.dp))
        }
    }
}

internal val KnowledgeDeckPalettesLight = listOf(
    listOf(Color(0xFFEDE9FE), Color(0xFFDDD6FE)), // Lavender
    listOf(Color(0xFFFEF3C7), Color(0xFFFFD1D8)), // Warm Amber / Peach
    listOf(Color(0xFFD1FAE5), Color(0xFFA7F3D0)), // Mint / Emerald
    listOf(Color(0xFFFCE7F3), Color(0xFFFBCFE8)), // Rose / Pink
    listOf(Color(0xFFCFFAFE), Color(0xFFA5F3FC)), // Cyan / Sky
    listOf(Color(0xFFE0E7FF), Color(0xFFC7D2FE))  // Periwinkle
)

internal val KnowledgeDeckPalettesDark = listOf(
    listOf(Color(0xFF312E81).copy(alpha = 0.65f), Color(0xFF3730A3).copy(alpha = 0.45f)),
    listOf(Color(0xFF78350F).copy(alpha = 0.65f), Color(0xFF92400E).copy(alpha = 0.45f)),
    listOf(Color(0xFF064E3B).copy(alpha = 0.65f), Color(0xFF065F46).copy(alpha = 0.45f)),
    listOf(Color(0xFF831843).copy(alpha = 0.65f), Color(0xFF9D174D).copy(alpha = 0.45f)),
    listOf(Color(0xFF164E63).copy(alpha = 0.65f), Color(0xFF155E75).copy(alpha = 0.45f)),
    listOf(Color(0xFF1E3A8A).copy(alpha = 0.65f), Color(0xFF1D4ED8).copy(alpha = 0.45f))
)

@OptIn(ExperimentalMaterial3Api::class)

@Composable
internal fun KnowledgeDeckStackCard(
    insight: KnowledgeInsight,
    category: KnowledgeInsightCategory,
    previewMedia: List<MediaItem>,
    accentIndex: Int,
    onClick: () -> Unit,
    fallbackCoverUri: String? = null
) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val layerColors = remember(accentIndex, isDark) {
        val list = if (isDark) KnowledgeDeckPalettesDark else KnowledgeDeckPalettesLight
        list[accentIndex % list.size]
    }
    val dateStr = remember(insight.updatedAtMillis, insight.createdAtMillis) {
        val ts = if (insight.updatedAtMillis > 0L) insight.updatedAtMillis else insight.createdAtMillis
        if (ts > 0L) SimpleDateFormat("MMM dd", Locale.US).format(Date(ts)) else ""
    }
    val coverItem = previewMedia.firstOrNull { it.uri.isNotBlank() }
    val coverUri = coverItem?.uri ?: fallbackCoverUri?.takeIf { it.isNotBlank() }
    val coverIsVideo = coverItem?.isVideo == true || (coverUri?.contains("/video/", ignoreCase = true) == true)
    val cardShape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp, bottom = 8.dp)
    ) {
        // Layer 2 (Backmost stacked card - offset 8dp bottom-right)
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 8.dp, y = 8.dp)
                .background(layerColors[1], shape = cardShape)
                .border(1.dp, layerColors[1].copy(alpha = 0.85f), shape = cardShape)
        )

        // Layer 1 (Middle stacked card - offset 4dp bottom-right)
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 4.dp, y = 4.dp)
                .background(layerColors[0], shape = cardShape)
                .border(1.dp, layerColors[0].copy(alpha = 0.9f), shape = cardShape)
        )

        // Front Main Card
        Surface(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            shadowElevation = if (isDark) 1.dp else 3.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.35f else 0.45f)
            )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Hero Cover (Photo or Soft Pastel Category Canvas)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 16.dp, bottomEnd = 16.dp))
                        .background(layerColors[0].copy(alpha = if (isDark) 0.55f else 0.72f))
                ) {
                    if (coverUri != null) {
                        val coverRequest = remember(coverUri, coverIsVideo) {
                            if (coverIsVideo) {
                                ThumbnailUtils.buildThumbnailRequest(context, coverUri)
                            } else {
                                ImageRequest.Builder(context)
                                    .data(android.net.Uri.parse(coverUri))
                                    .size(1080, 1080)
                                    .precision(coil.size.Precision.INEXACT)
                                    .placeholderMemoryCacheKey(ThumbnailUtils.mediaThumbnailKey(coverUri))
                                    .diskCacheKey("${coverUri}:kg-card-cover")
                                    .memoryCacheKey("${coverUri}:kg-card-cover")
                                    .crossfade(false)
                                    .build()
                            }
                        }
                        AsyncImage(
                            model = coverRequest,
                            contentDescription = insight.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.35f else 0.75f),
                                modifier = Modifier.size(56.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = sectionIconForInsightCategory(category),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (insight.isPinned) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .size(24.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.PushPin,
                                    contentDescription = "Pinned",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }

                // Info section beneath cover
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 11.dp, end = 11.dp, top = 9.dp, bottom = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = insight.title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 18.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (insight.body.isNotBlank()) {
                        Text(
                            text = insight.body,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val meta = buildString {
                        if (previewMedia.isNotEmpty()) {
                            append("${previewMedia.size} ${if (previewMedia.size == 1) "photo" else "photos"}")
                        }
                        if (dateStr.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(dateStr)
                        }
                    }
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}


@Composable
internal fun KnowledgeNodeDeckCard(
    node: KnowledgeNode,
    previewMedia: List<MediaItem>,
    accentIndex: Int,
    onClick: () -> Unit,
    fallbackCoverUri: String? = null
) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    val layerColors = remember(accentIndex, isDark) {
        val list = if (isDark) KnowledgeDeckPalettesDark else KnowledgeDeckPalettesLight
        list[accentIndex % list.size]
    }
    val dateStr = remember(node.lastSeenMillis, node.updatedAtMillis) {
        val ts = if (node.lastSeenMillis > 0L) node.lastSeenMillis else node.updatedAtMillis
        if (ts > 0L) SimpleDateFormat("MMM dd", Locale.US).format(Date(ts)) else ""
    }
    val coverItem = previewMedia.firstOrNull { it.uri.isNotBlank() }
    val coverUri = coverItem?.uri ?: fallbackCoverUri?.takeIf { it.isNotBlank() }
    val coverIsVideo = coverItem?.isVideo == true || (coverUri?.contains("/video/", ignoreCase = true) == true)
    val cardShape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 8.dp, bottom = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 8.dp, y = 8.dp)
                .background(layerColors[1], shape = cardShape)
                .border(1.dp, layerColors[1].copy(alpha = 0.85f), shape = cardShape)
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 4.dp, y = 4.dp)
                .background(layerColors[0], shape = cardShape)
                .border(1.dp, layerColors[0].copy(alpha = 0.9f), shape = cardShape)
        )
        Surface(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            shadowElevation = if (isDark) 1.dp else 3.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.35f else 0.45f)
            )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 16.dp, bottomEnd = 16.dp))
                        .background(layerColors[0].copy(alpha = if (isDark) 0.55f else 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (coverUri != null) {
                        val coverRequest = remember(coverUri, coverIsVideo) {
                            if (coverIsVideo) {
                                ThumbnailUtils.buildThumbnailRequest(context, coverUri)
                            } else {
                                ImageRequest.Builder(context)
                                    .data(android.net.Uri.parse(coverUri))
                                    .size(1080, 1080)
                                    .precision(coil.size.Precision.INEXACT)
                                    .placeholderMemoryCacheKey(ThumbnailUtils.mediaThumbnailKey(coverUri))
                                    .diskCacheKey("${coverUri}:kg-card-cover")
                                    .memoryCacheKey("${coverUri}:kg-card-cover")
                                    .crossfade(false)
                                    .build()
                            }
                        }
                        AsyncImage(
                            model = coverRequest,
                            contentDescription = node.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.38f else 0.78f),
                            modifier = Modifier.size(56.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = iconForNodeType(node.type),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 11.dp, end = 11.dp, top = 9.dp, bottom = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 18.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (node.summary.isNotBlank()) {
                        Text(
                            text = node.summary,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val meta = buildString {
                        val photoCount = previewMedia.size.coerceAtLeast(node.evidenceCount)
                        if (photoCount > 0) {
                            append("$photoCount ${if (photoCount == 1) "memory" else "memories"}")
                        }
                        if (dateStr.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append(dateStr)
                        }
                    }
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}


@Composable
internal fun EmptyKnowledgeCard(
    title: String,
    cardBackground: Color,
    cardBorder: BorderStroke
) {
    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

internal fun iconForNodeType(type: KnowledgeNodeType) = when (type) {
    KnowledgeNodeType.PERSON -> Icons.Default.Face
    KnowledgeNodeType.PLACE -> Icons.Default.Place
    KnowledgeNodeType.CONCEPT -> Icons.Default.Tag
    KnowledgeNodeType.EPISODE -> Icons.Default.CalendarMonth
    KnowledgeNodeType.NOTE -> Icons.Default.Notes
    KnowledgeNodeType.ALBUM -> Icons.Default.Photo
    KnowledgeNodeType.MEDIA -> Icons.Default.Photo
}


/**
 * One-shot grounded evidence highlight request passed from a clicked Knowledge claim
 * to [ViewerScreen] so the viewer highlights the exact OCR bounding box on the photo.
 */
data class KnowledgeEvidenceHighlight(
    val mediaUri: String,
    val bboxJson: String,
    val quote: String = "",
    val requestedAtMillis: Long = System.currentTimeMillis()
)

object KnowledgeEvidenceHighlightBus {
    private val _activeHighlight = kotlinx.coroutines.flow.MutableStateFlow<KnowledgeEvidenceHighlight?>(null)
    val activeHighlight: kotlinx.coroutines.flow.StateFlow<KnowledgeEvidenceHighlight?> = _activeHighlight

    fun requestHighlight(mediaUri: String, bboxJson: String, quote: String = "") {
        if (mediaUri.isBlank() || bboxJson.isBlank()) return
        _activeHighlight.value = KnowledgeEvidenceHighlight(
            mediaUri = mediaUri,
            bboxJson = bboxJson,
            quote = quote
        )
    }

    fun clear() {
        _activeHighlight.value = null
    }
}

data class EvidenceNormalizedRect(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float
)

/**
 * Parses a stored grounded evidence `bboxJson` (`{"x1":..,"y1":..,"x2":..,"y2":..}`) into
 * normalized `[0f..1f]` coordinates, gracefully normalizing pixel coordinates if needed.
 */
internal fun parseEvidenceBboxNormalized(
    bboxJson: String?,
    intrinsicWidth: Int = 0,
    intrinsicHeight: Int = 0
): EvidenceNormalizedRect? {
    if (bboxJson.isNullOrBlank()) return null
    return runCatching {
        val obj = org.json.JSONObject(bboxJson)
        var x1 = obj.optDouble("x1", Double.NaN).toFloat()
        var y1 = obj.optDouble("y1", Double.NaN).toFloat()
        var x2 = obj.optDouble("x2", Double.NaN).toFloat()
        var y2 = obj.optDouble("y2", Double.NaN).toFloat()
        if (x1.isNaN() || y1.isNaN() || x2.isNaN() || y2.isNaN()) return@runCatching null
        if (x2 > 1.01f || y2 > 1.01f) {
            if (intrinsicWidth > 0 && intrinsicHeight > 0) {
                x1 /= intrinsicWidth.toFloat()
                x2 /= intrinsicWidth.toFloat()
                y1 /= intrinsicHeight.toFloat()
                y2 /= intrinsicHeight.toFloat()
            } else {
                return@runCatching null
            }
        }
        val nx1 = minOf(x1, x2).coerceIn(0f, 1f)
        val ny1 = minOf(y1, y2).coerceIn(0f, 1f)
        val nx2 = maxOf(x1, x2).coerceIn(0f, 1f)
        val ny2 = maxOf(y1, y2).coerceIn(0f, 1f)
        if (nx2 - nx1 < 0.002f || ny2 - ny1 < 0.002f) return@runCatching null
        EvidenceNormalizedRect(nx1, ny1, nx2, ny2)
    }.getOrNull()
}

/**
 * Draws a translucent glowing highlight box over the grounded OCR region inside the photo viewer.
 */
@Composable
internal fun KnowledgeEvidenceHighlightOverlay(
    bboxJson: String,
    intrinsicWidth: Int,
    intrinsicHeight: Int,
    modifier: Modifier = Modifier
) {
    val normRect = remember(bboxJson, intrinsicWidth, intrinsicHeight) {
        parseEvidenceBboxNormalized(bboxJson, intrinsicWidth, intrinsicHeight)
    } ?: return
    val accent = MaterialTheme.colorScheme.primary

    Canvas(modifier = modifier) {
        val fitted = ViewerTextSelectionGeometry.computeFittedImageRect(
            containerWidth = size.width,
            containerHeight = size.height,
            imageWidth = intrinsicWidth,
            imageHeight = intrinsicHeight
        )
        if (fitted.width <= 0f || fitted.height <= 0f) return@Canvas
        val pad = 4.dp.toPx()
        val left = (fitted.left + normRect.x1 * fitted.width - pad).coerceAtLeast(fitted.left)
        val top = (fitted.top + normRect.y1 * fitted.height - pad).coerceAtLeast(fitted.top)
        val right = (fitted.left + normRect.x2 * fitted.width + pad).coerceAtMost(fitted.left + fitted.width)
        val bottom = (fitted.top + normRect.y2 * fitted.height + pad).coerceAtMost(fitted.top + fitted.height)
        val w = (right - left).coerceAtLeast(8.dp.toPx())
        val h = (bottom - top).coerceAtLeast(8.dp.toPx())
        val corner = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx(), 6.dp.toPx())

        drawRoundRect(
            color = accent.copy(alpha = 0.24f),
            topLeft = Offset(left, top),
            size = androidx.compose.ui.geometry.Size(w, h),
            cornerRadius = corner
        )
        drawRoundRect(
            color = accent.copy(alpha = 0.92f),
            topLeft = Offset(left, top),
            size = androidx.compose.ui.geometry.Size(w, h),
            cornerRadius = corner,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5.dp.toPx())
        )
    }
}
