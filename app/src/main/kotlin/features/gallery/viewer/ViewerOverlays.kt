package com.amresalehin.emre.gallery.viewer

import com.amresalehin.emre.core.ui.EmreTextField
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.ui.graphics.Shadow
import androidx.compose.material3.*
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.MediaItem
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExitToApp
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import java.io.File
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.gallery.albums.CollectionTile
import com.amresalehin.emre.people.ui.PeopleSheetSearchField

/**
 * Top action bar with back, share, favorite, and more options.
 */
@Composable
fun ViewerTopAppBar(
    isFavourite: Boolean,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onToggleFavourite: () -> Unit,
    onMore: () -> Unit,
    showFavourite: Boolean = true,
    showMore: Boolean = true,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .displayCutoutPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ViewerButton(Icons.Outlined.ArrowBack, "Back", onBack)
        Spacer(Modifier.weight(1f))
        ViewerButton(Icons.Outlined.Share, "Share", onShare)
        if (showFavourite) {
            ViewerButton(
                icon = if (isFavourite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                label = "Favourite",
                onClick = onToggleFavourite
            )
        }
        if (showMore) {
            ViewerButton(Icons.Outlined.MoreVert, "More", onMore)
        }
    }
}

/**
 * Story top bar with segmented progress indicators, memory title, and story controls.
 */
@Composable
fun ViewerStoryTopBar(
    storyTitle: String,
    currentIndex: Int,
    itemCount: Int,
    currentProgressProvider: () -> Float,
    isFavourite: Boolean,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onToggleFavourite: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .displayCutoutPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        val storyContentColor = MaterialTheme.colorScheme.onSurface
        // Segmented progress indicator drawn in a single Canvas pass without recomposing the bar at 60fps
        val count = itemCount.coerceAtLeast(1)
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp)
                .height(3.dp)
                .semantics {
                    contentDescription = "Story item ${currentIndex + 1} of $count"
                }
        ) {
            val gapPx = 4.dp.toPx()
            val totalGap = gapPx * (count - 1).coerceAtLeast(0)
            val segWidth = ((size.width - totalGap) / count).coerceAtLeast(1f)
            val radiusPx = 2.dp.toPx()
            val corner = androidx.compose.ui.geometry.CornerRadius(radiusPx, radiusPx)
            val bgColor = storyContentColor.copy(alpha = 0.30f)
            val isRtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
            val activeProgress = currentProgressProvider().coerceIn(0f, 1f)
            for (i in 0 until count) {
                val visualIndex = if (isRtl) (count - 1 - i) else i
                val left = visualIndex * (segWidth + gapPx)
                drawRoundRect(
                    color = bgColor,
                    topLeft = androidx.compose.ui.geometry.Offset(left, 0f),
                    size = androidx.compose.ui.geometry.Size(segWidth, size.height),
                    cornerRadius = corner
                )
                val segProgress = when {
                    i < currentIndex -> 1f
                    i == currentIndex -> activeProgress
                    else -> 0f
                }
                if (segProgress > 0f) {
                    val fillW = segWidth * segProgress
                    val fillLeft = if (isRtl) left + (segWidth - fillW) else left
                    drawRoundRect(
                        color = storyContentColor,
                        topLeft = androidx.compose.ui.geometry.Offset(fillLeft, 0f),
                        size = androidx.compose.ui.geometry.Size(fillW, size.height),
                        cornerRadius = corner
                    )
                }
            }
        }

        // Header with Back button, Title + subtitle, and action buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ViewerButton(Icons.Outlined.ArrowBack, "Close memory", onBack)
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                val storyTextShadow = viewerTextShadow(storyContentColor)
                Text(
                    text = storyTitle,
                    color = storyContentColor,
                    style = MaterialTheme.typography.titleMedium.copy(shadow = storyTextShadow),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = "${currentIndex + 1} of $itemCount",
                    color = storyContentColor.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelSmall.copy(shadow = storyTextShadow)
                )
            }
            ViewerButton(Icons.Outlined.Share, "Share", onShare)
            ViewerButton(
                icon = if (isFavourite) Icons.Default.Favorite else Icons.Outlined.FavoriteBorder,
                label = "Favourite",
                onClick = onToggleFavourite
            )
            ViewerButton(Icons.Outlined.MoreVert, "More", onMore)
        }
    }
}

private data class ConstellationCard(
    val xOffsetDp: Float,
    val yOffsetDp: Float,
    val widthDp: Float,
    val heightDp: Float,
    val cornerRadiusDp: Float,
    val alpha: Float,
    val zIndex: Float,
    val borderAlpha: Float
)

private data class AmbientSparkle(
    val xRatio: Float,
    val yRatio: Float,
    val sizeDp: Float,
    val alpha: Float
)

private val MemorySparkles = listOf(
    AmbientSparkle(0.18f, 0.28f, 2.5f, 0.45f),
    AmbientSparkle(0.25f, 0.22f, 1.8f, 0.35f),
    AmbientSparkle(0.35f, 0.16f, 3.0f, 0.55f),
    AmbientSparkle(0.48f, 0.14f, 2.0f, 0.40f),
    AmbientSparkle(0.62f, 0.15f, 2.4f, 0.50f),
    AmbientSparkle(0.74f, 0.20f, 1.8f, 0.30f),
    AmbientSparkle(0.82f, 0.26f, 2.8f, 0.60f),
    AmbientSparkle(0.88f, 0.38f, 2.0f, 0.35f),
    AmbientSparkle(0.12f, 0.42f, 2.2f, 0.40f),
    AmbientSparkle(0.15f, 0.55f, 3.2f, 0.65f),
    AmbientSparkle(0.85f, 0.52f, 2.5f, 0.45f),
    AmbientSparkle(0.82f, 0.62f, 2.0f, 0.35f),
    AmbientSparkle(0.24f, 0.66f, 2.6f, 0.50f),
    AmbientSparkle(0.38f, 0.70f, 1.8f, 0.30f),
    AmbientSparkle(0.55f, 0.72f, 2.8f, 0.55f),
    AmbientSparkle(0.68f, 0.68f, 2.2f, 0.40f),
    AmbientSparkle(0.50f, 0.24f, 2.0f, 0.45f),
    AmbientSparkle(0.42f, 0.32f, 1.5f, 0.35f),
    AmbientSparkle(0.58f, 0.30f, 1.5f, 0.35f),
    AmbientSparkle(0.70f, 0.40f, 2.0f, 0.40f),
    AmbientSparkle(0.30f, 0.44f, 2.0f, 0.40f)
)

private val ConstellationCards = listOf(
    // 0: Center Hero Card (Largest, front and center)
    ConstellationCard(0f, -24f, 112f, 150f, 18f, 1.0f, 20f, 0.35f),

    // 1-8: Tier 1 Inner Ring (surrounding the hero card)
    ConstellationCard(-76f, -76f, 80f, 96f, 14f, 0.95f, 12f, 0.28f),
    ConstellationCard(78f, -72f, 82f, 96f, 14f, 0.95f, 12f, 0.28f),
    ConstellationCard(-74f, 62f, 80f, 94f, 14f, 0.95f, 12f, 0.28f),
    ConstellationCard(80f, 58f, 82f, 96f, 14f, 0.95f, 12f, 0.28f),
    ConstellationCard(-100f, -6f, 74f, 90f, 13f, 0.90f, 10f, 0.24f),
    ConstellationCard(102f, -4f, 76f, 92f, 13f, 0.90f, 10f, 0.24f),
    ConstellationCard(-2f, -126f, 70f, 86f, 13f, 0.90f, 10f, 0.24f),
    ConstellationCard(2f, 102f, 72f, 88f, 13f, 0.90f, 10f, 0.24f),

    // 9-22: Tier 2 Mid Ring (medium cards forming the body of the nebula)
    ConstellationCard(-128f, -76f, 52f, 64f, 10f, 0.82f, 6f, 0.20f),
    ConstellationCard(130f, -66f, 54f, 66f, 10f, 0.82f, 6f, 0.20f),
    ConstellationCard(-130f, 50f, 52f, 64f, 10f, 0.82f, 6f, 0.20f),
    ConstellationCard(126f, 56f, 54f, 66f, 10f, 0.82f, 6f, 0.20f),
    ConstellationCard(-56f, -152f, 50f, 62f, 10f, 0.80f, 6f, 0.20f),
    ConstellationCard(60f, -148f, 50f, 62f, 10f, 0.80f, 6f, 0.20f),
    ConstellationCard(-50f, 138f, 50f, 62f, 10f, 0.80f, 6f, 0.20f),
    ConstellationCard(54f, 134f, 50f, 62f, 10f, 0.80f, 6f, 0.20f),
    ConstellationCard(-148f, -10f, 48f, 58f, 10f, 0.78f, 5f, 0.18f),
    ConstellationCard(150f, -6f, 48f, 58f, 10f, 0.78f, 5f, 0.18f),
    ConstellationCard(-94f, -136f, 48f, 56f, 10f, 0.78f, 5f, 0.18f),
    ConstellationCard(98f, -130f, 48f, 56f, 10f, 0.78f, 5f, 0.18f),
    ConstellationCard(-98f, 120f, 48f, 56f, 10f, 0.78f, 5f, 0.18f),
    ConstellationCard(100f, 116f, 48f, 56f, 10f, 0.78f, 5f, 0.18f),

    // 23-36: Tier 3 Outer Ring (smaller softly fading peripheral cards)
    ConstellationCard(-168f, -54f, 34f, 40f, 8f, 0.60f, 2f, 0.14f),
    ConstellationCard(170f, -48f, 34f, 40f, 8f, 0.60f, 2f, 0.14f),
    ConstellationCard(-164f, 42f, 34f, 40f, 8f, 0.60f, 2f, 0.14f),
    ConstellationCard(166f, 38f, 34f, 40f, 8f, 0.60f, 2f, 0.14f),
    ConstellationCard(-114f, -182f, 32f, 38f, 7f, 0.55f, 2f, 0.12f),
    ConstellationCard(112f, -176f, 32f, 38f, 7f, 0.55f, 2f, 0.12f),
    ConstellationCard(-110f, 164f, 32f, 38f, 7f, 0.55f, 2f, 0.12f),
    ConstellationCard(108f, 160f, 32f, 38f, 7f, 0.55f, 2f, 0.12f),
    ConstellationCard(-2f, -188f, 30f, 36f, 7f, 0.50f, 1f, 0.12f),
    ConstellationCard(0f, 174f, 30f, 36f, 7f, 0.50f, 1f, 0.12f),
    ConstellationCard(-178f, -6f, 30f, 36f, 7f, 0.50f, 1f, 0.12f),
    ConstellationCard(180f, -2f, 30f, 36f, 7f, 0.50f, 1f, 0.12f),
    ConstellationCard(-142f, -114f, 30f, 36f, 7f, 0.50f, 1f, 0.12f),
    ConstellationCard(144f, -108f, 30f, 36f, 7f, 0.50f, 1f, 0.12f)
)

/**
 * End-of-memories constellation screen with real thumbnails from the stories,
 * sparkling ambient dust, and dedicated Replay and Close pill buttons.
 * Stays visible indefinitely without automatic dismissal.
 */
@Composable
fun EndOfStoryOverlay(
    storyItems: List<MediaItem> = emptyList(),
    storyTitle: String = "",
    itemCount: Int = storyItems.size,
    onReplay: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current

    // Fade-in animation for smooth celestial transition
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        visible = true
    }
    val alphaAnim by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
        label = "end_of_story_alpha"
    )
    val scaleAnim by animateFloatAsState(
        targetValue = if (visible) 1f else 0.94f,
        animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
        label = "end_of_story_scale"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF09090D))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* Consume taps on background */ }
    ) {
        // Ambient starlight sparkles
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = alphaAnim }
        ) {
            val w = size.width
            val h = size.height
            for (sparkle in MemorySparkles) {
                val cx = sparkle.xRatio * w
                val cy = sparkle.yRatio * h
                val r = sparkle.sizeDp.dp.toPx()
                drawCircle(
                    color = Color.White.copy(alpha = sparkle.alpha * 0.75f),
                    radius = r,
                    center = Offset(cx, cy)
                )
            }
        }

        // Spherical constellation of real thumbnail cards
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = alphaAnim
                    scaleX = scaleAnim
                    scaleY = scaleAnim
                },
            contentAlignment = Alignment.Center
        ) {
            for ((index, card) in ConstellationCards.withIndex()) {
                val item = if (storyItems.isNotEmpty()) {
                    storyItems[index % storyItems.size]
                } else null

                val targetWidthPx = (card.widthDp * density.density).toInt().coerceAtLeast(80)
                val targetHeightPx = (card.heightDp * density.density).toInt().coerceAtLeast(80)

                Box(
                    modifier = Modifier
                        .offset(x = card.xOffsetDp.dp, y = card.yOffsetDp.dp)
                        .size(width = card.widthDp.dp, height = card.heightDp.dp)
                        .zIndex(card.zIndex)
                        .graphicsLayer { alpha = card.alpha }
                        .shadow(
                            elevation = if (card.zIndex >= 15f) 12.dp else if (card.zIndex >= 10f) 6.dp else 2.dp,
                            shape = RoundedCornerShape(card.cornerRadiusDp.dp),
                            clip = false
                        )
                        .clip(RoundedCornerShape(card.cornerRadiusDp.dp))
                        .background(Color(0xFF16161B))
                        .border(
                            BorderStroke(
                                width = if (card.zIndex >= 15f) 1.2.dp else 1.dp,
                                color = Color.White.copy(alpha = card.borderAlpha)
                            ),
                            shape = RoundedCornerShape(card.cornerRadiusDp.dp)
                        )
                ) {
                    if (item != null) {
                        AsyncImage(
                            model = remember(item.uri, context) {
                                ThumbnailUtils.buildThumbnailRequest(
                                    context = context,
                                    uri = item.uri,
                                    widthPx = targetWidthPx,
                                    heightPx = targetHeightPx
                                )
                            },
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        // Fallback icon if no items are loaded
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Image,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.35f),
                                modifier = Modifier.size((card.widthDp * 0.35f).dp)
                            )
                        }
                    }

                    // Subtle darkening glass overlay
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Black.copy(alpha = 0.08f),
                                        Color.Black.copy(alpha = 0.28f)
                                    )
                                )
                            )
                    )
                }
            }
        }

        // Replay and Close action pill buttons side-by-side
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 44.dp)
                .graphicsLayer { alpha = alphaAnim },
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Replay Button
            Box(
                modifier = Modifier
                    .width(80.dp)
                    .height(48.dp)
                    .border(
                        BorderStroke(1.dp, Color.White.copy(alpha = 0.40f)),
                        RoundedCornerShape(24.dp)
                    )
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(bounded = true, color = Color.White),
                        onClick = onReplay
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "Replay memories",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }

            // Close Button
            Box(
                modifier = Modifier
                    .width(80.dp)
                    .height(48.dp)
                    .border(
                        BorderStroke(1.dp, Color.White.copy(alpha = 0.40f)),
                        RoundedCornerShape(24.dp)
                    )
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(bounded = true, color = Color.White),
                        onClick = onClose
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Close memories",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

/**
 * Bottom action bar with Lock, Archive, Move (for move to folder), Delete/Restore buttons.
 */
@Composable
fun ViewerBottomActionBar(
    isBin: Boolean,
    isHidden: Boolean = false,
    isArchived: Boolean = false,
    onToggleBin: () -> Unit,
    onToggleHide: () -> Unit = {},
    onToggleArchive: () -> Unit = {},
    onMove: () -> Unit = {},
    onEdit: (() -> Unit)? = null,
    onDeletePermanently: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isBin) {
            ViewerAction(
                icon = Icons.Outlined.Restore,
                label = "Restore",
                onClick = onToggleBin,
                modifier = Modifier.testTag("viewer_restore_button")
            )
            if (onDeletePermanently != null) {
                ViewerAction(
                    icon = Icons.Outlined.DeleteForever,
                    label = "Delete permanently",
                    onClick = onDeletePermanently,
                    modifier = Modifier.testTag("viewer_delete_permanently_button")
                )
            }
        } else {
            // Edit button (launches full bundled ImageToolbox)
            if (onEdit != null) {
                ViewerAction(
                    icon = Icons.Outlined.Tune,
                    label = "Edit",
                    onClick = onEdit,
                    modifier = Modifier.testTag("viewer_edit_button")
                )
            }

            // Lock button
            ViewerAction(
                icon = if (isHidden) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                label = if (isHidden) "Unlock" else "Lock",
                onClick = onToggleHide,
                modifier = Modifier.testTag("viewer_lock_button")
            )

            // Archive button
            ViewerAction(
                icon = if (isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                label = if (isArchived) "Unarchive" else "Archive",
                onClick = onToggleArchive,
                modifier = Modifier.testTag("viewer_archive_button")
            )

            // Album button (adds/removes from virtual custom albums)
            ViewerAction(
                icon = Icons.Outlined.PhotoAlbum,
                label = "Album",
                onClick = onMove,
                modifier = Modifier.testTag("viewer_move_button")
            )

            // Delete button
            ViewerAction(
                icon = Icons.Outlined.DeleteOutline,
                label = "Delete",
                onClick = onToggleBin,
                modifier = Modifier.testTag("viewer_delete_button")
            )
        }
    }
}

private data class ViewerMoreTile(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

/**
 * 2-tile-per-row overflow menu for Viewer actions not already exposed on the main bars.
 * In Story mode (where the bottom bar is hidden), Quick Actions are included at the top.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerMoreBottomSheet(
    itemName: String = "",
    isBin: Boolean,
    isHidden: Boolean,
    isArchived: Boolean,
    isVideo: Boolean = false,
    isAudio: Boolean = false,
    isStoryMode: Boolean = false,
    onToggleBin: () -> Unit,
    onToggleHide: () -> Unit,
    onToggleArchive: () -> Unit,
    onMove: (() -> Unit)? = null,
    onDeletePermanently: (() -> Unit)? = null,
    onShowDetails: () -> Unit,
    onRename: (() -> Unit)? = null,
    onMoveToFolder: (() -> Unit)? = null,
    onCopyToFolder: (() -> Unit)? = null,
    onRevealInFiles: (() -> Unit)? = null,
    onConvertCompress: (() -> Unit)? = null,
    onMakeSticker: (() -> Unit)? = null,
    onSetAsWallpaper: (() -> Unit)? = null,
    onPrint: (() -> Unit)? = null,
    onOpenWith: (() -> Unit)? = null,
    onCopyMedia: (() -> Unit)? = null,
    onCopyPath: (() -> Unit)? = null,
    onAddShortcut: (() -> Unit)? = null,
    onOpenMap: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val storyActions = remember(isStoryMode, isBin, isHidden, isArchived, onMove, onDeletePermanently, onDismiss, onToggleBin, onToggleHide, onToggleArchive) {
        if (!isStoryMode) {
            emptyList()
        } else if (isBin) {
            buildList {
                add(ViewerMoreTile("Restore", "Return to gallery", Icons.Outlined.Restore) { onDismiss(); onToggleBin() })
                if (onDeletePermanently != null) {
                    add(ViewerMoreTile("Delete Forever", "Remove permanently", Icons.Outlined.DeleteForever) { onDismiss(); onDeletePermanently() })
                }
            }
        } else {
            buildList {
                if (onMove != null) {
                    add(ViewerMoreTile("Add To Album", "Virtual albums", Icons.Outlined.PhotoAlbum) { onDismiss(); onMove() })
                }
                add(
                    ViewerMoreTile(
                        title = if (isHidden) "Unlock" else "Lock",
                        subtitle = if (isHidden) "Return to gallery" else "Locked folder",
                        icon = if (isHidden) Icons.Outlined.LockOpen else Icons.Outlined.Lock
                    ) { onDismiss(); onToggleHide() }
                )
                add(
                    ViewerMoreTile(
                        title = if (isArchived) "Unarchive" else "Archive",
                        subtitle = if (isArchived) "Restore to grid" else "Hide from grid",
                        icon = if (isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive
                    ) { onDismiss(); onToggleArchive() }
                )
                add(ViewerMoreTile("Move To Bin", "Delete item", Icons.Outlined.DeleteOutline) { onDismiss(); onToggleBin() })
            }
        }
    }

    val fileAndFolderTiles = buildList {
        if (!isBin) {
            if (onRename != null) {
                add(ViewerMoreTile("Rename", "Change file name", Icons.Outlined.Edit) { onDismiss(); onRename() })
            }
            if (onMoveToFolder != null) {
                add(ViewerMoreTile("Move To Folder", "Device storage", Icons.Default.DriveFileMove) { onDismiss(); onMoveToFolder() })
            }
            if (onCopyToFolder != null) {
                add(ViewerMoreTile("Copy To Folder", "Duplicate file", Icons.Outlined.Folder) { onDismiss(); onCopyToFolder() })
            }
        }
        if (onRevealInFiles != null) {
            add(ViewerMoreTile("Reveal In Files", "File Explorer", Icons.Default.FolderOpen) { onDismiss(); onRevealInFiles() })
        }
    }

    val exportAndShareTiles = buildList {
        if (!isAudio && !isBin && onMakeSticker != null) {
            add(ViewerMoreTile("Make Sticker", "AI subject cutout", Icons.Outlined.AutoAwesome) { onDismiss(); onMakeSticker() })
        }
        if (!isVideo && !isAudio && !isBin && onConvertCompress != null) {
            add(ViewerMoreTile("Convert", "Format & compress", Icons.Default.CompareArrows) { onDismiss(); onConvertCompress() })
        }
        if (!isVideo && !isAudio && onSetAsWallpaper != null) {
            add(ViewerMoreTile("Set As Wallpaper", "Home or lock", Icons.Default.Image) { onDismiss(); onSetAsWallpaper() })
        }
        if (!isVideo && !isAudio && onPrint != null) {
            add(ViewerMoreTile("Print", "System print", Icons.Default.InsertDriveFile) { onDismiss(); onPrint() })
        }
        if (onOpenWith != null) {
            add(ViewerMoreTile("Open With", "External app", Icons.Outlined.ExitToApp) { onDismiss(); onOpenWith() })
        }
        if (onCopyMedia != null) {
            add(ViewerMoreTile("Copy Media", "To clipboard", Icons.Default.ContentCopy) { onDismiss(); onCopyMedia() })
        }
        if (onCopyPath != null) {
            add(ViewerMoreTile("Copy Path", "Storage path", Icons.Default.Description) { onDismiss(); onCopyPath() })
        }
        if (!isBin && onAddShortcut != null) {
            add(ViewerMoreTile("Add Shortcut", "Pin to home", Icons.Default.PushPin) { onDismiss(); onAddShortcut() })
        }
    }

    val inspectTiles = buildList {
        add(ViewerMoreTile("Media Info", "Details & EXIF", Icons.Outlined.Info) { onDismiss(); onShowDetails() })
        if (onOpenMap != null) {
            add(ViewerMoreTile("View On Map", "Show location", Icons.Default.Map) { onDismiss(); onOpenMap() })
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (storyActions.isNotEmpty()) {
                ViewerMoreTileSection(header = "Quick Actions", tiles = storyActions)
            }
            if (fileAndFolderTiles.isNotEmpty()) {
                ViewerMoreTileSection(header = "File & Folder", tiles = fileAndFolderTiles)
            }
            if (exportAndShareTiles.isNotEmpty()) {
                ViewerMoreTileSection(header = "Export & Share", tiles = exportAndShareTiles)
            }
            if (inspectTiles.isNotEmpty()) {
                ViewerMoreTileSection(header = "Inspect", tiles = inspectTiles)
            }
        }
    }
}

@Composable
private fun ViewerMoreTileSection(
    header: String,
    tiles: List<ViewerMoreTile>
) {
    val tileTint = MaterialTheme.colorScheme.onSurface
    val tileBg = MaterialTheme.colorScheme.surfaceContainerHigh
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = header,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        tiles.chunked(2).forEach { rowTiles ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rowTiles.forEach { tile ->
                    CollectionTile(
                        title = tile.title,
                        count = tile.subtitle,
                        icon = tile.icon,
                        iconTint = tileTint,
                        iconBg = tileBg,
                        onClick = tile.onClick,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (rowTiles.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun ViewerRenameDialog(
    currentName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var nameInput by remember(currentName) { mutableStateOf(currentName) }
    val trimmed = nameInput.trim()
    val hasInvalidChars = trimmed.any { it in "/\\:*?\"<>|" }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface) },
        title = { Text("Rename File") },
        text = {
            EmreTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                singleLine = true,
                isError = hasInvalidChars,
                supportingText = if (hasInvalidChars) {
                    { Text("File name cannot contain / \\ : * ? \" < > |") }
                } else null,
                label = { Text("File Name") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = trimmed.isNotEmpty() && trimmed != currentName && !hasInvalidChars,
                onClick = { onConfirm(trimmed) }
            ) {
                Text("Rename")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ViewerDeviceFolderPickerSheet(
    title: String,
    folderPaths: List<String>,
    rootDirPath: String,
    onSelectFolder: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filteredFolders = remember(folderPaths, query) {
        val q = query.trim()
        if (q.isEmpty()) folderPaths
        else folderPaths.filter { it.contains(q, ignoreCase = true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            PeopleSheetSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search device folders..."
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(filteredFolders, key = { it }) { relPath ->
                    val displayName = relPath.trimEnd('/').substringAfterLast('/').ifBlank { relPath }
                    Surface(
                        onClick = {
                            val dir = File(rootDirPath, relPath.trim('/'))
                            onSelectFolder(dir.absolutePath)
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Text(
                                    text = relPath.trimEnd('/'),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
