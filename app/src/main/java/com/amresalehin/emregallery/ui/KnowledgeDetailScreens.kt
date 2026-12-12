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
import androidx.compose.foundation.lazy.grid.GridItemSpan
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
internal fun KnowledgeInsightStackDetailScreen(
    insight: KnowledgeInsight,
    category: KnowledgeInsightCategory,
    previewMedia: List<MediaItem>,
    pageBackground: Color,
    onClose: () -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onTogglePin: () -> Unit,
    onExploreNode: () -> Unit,
    onDelete: () -> Unit,
    onEditInsight: ((String, String) -> Unit)? = null,
    onMuteInsight: (() -> Unit)? = null
) {
    val isDark = isSystemInDarkTheme()
    var menuExpanded by remember { mutableStateOf(false) }
    var isDrawerExpanded by remember { mutableStateOf(true) }
    var isGridView by remember(insight.id) { mutableStateOf(false) }
    var showEditDialog by remember(insight.id) { mutableStateOf(false) }

    var currentIndex by remember(insight.id) { mutableIntStateOf(0) }
    val activeIndex = currentIndex.coerceIn(0, (previewMedia.size - 1).coerceAtLeast(0))
    val activeItem = previewMedia.getOrNull(activeIndex)

    val formattedDate = remember(insight.updatedAtMillis, insight.createdAtMillis) {
        val ts = if (insight.updatedAtMillis > 0L) insight.updatedAtMillis else insight.createdAtMillis
        if (ts > 0L) SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault()).format(Date(ts)) else ""
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // 1. Top Bar with Circular Back Button and Circular More Button (matches Saved Library)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.size(44.dp)
                ) {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (previewMedia.isNotEmpty()) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 3.dp,
                            tonalElevation = 2.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.size(44.dp)
                        ) {
                            IconButton(onClick = { isGridView = !isGridView }) {
                                Icon(
                                    imageVector = if (isGridView) Icons.Default.Layers else Icons.Default.GridView,
                                    contentDescription = if (isGridView) "Switch to stack view" else "Switch to grid view",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Box {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 3.dp,
                            tonalElevation = 2.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.size(44.dp)
                        ) {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreHoriz,
                                    contentDescription = "More",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            if (activeItem != null) {
                            DropdownMenuItem(
                                text = { Text("Open photo") },
                                leadingIcon = { Icon(Icons.Default.Photo, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenMedia(activeItem)
                                }
                            )
                        }
                        if (insight.relatedNodeIds.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Explore node") },
                                leadingIcon = { Icon(Icons.Default.Explore, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    onExploreNode()
                                }
                            )
                        }
                        if (onEditInsight != null) {
                            DropdownMenuItem(
                                text = { Text("Edit / Verify fact") },
                                leadingIcon = { Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    showEditDialog = true
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (insight.isPinned) "Unpin" else "Pin") },
                            leadingIcon = { Icon(Icons.Default.PushPin, null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuExpanded = false
                                onTogglePin()
                            }
                        )
                        if (onMuteInsight != null) {
                            DropdownMenuItem(
                                text = { Text("Mute from graph") },
                                leadingIcon = { Icon(Icons.Default.VisibilityOff, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    onMuteInsight()
                                }
                            )
                        }
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                leadingIcon = { Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    onDelete()
                                }
                            )
                        }
                    }
                }
            }

            // 2. Upper Interactive Stacked Photo Deck (matches MediaStackDetailTab)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewMedia.isEmpty()) {
                        val palette = if (isDark) KnowledgeDeckPalettesDark[0] else KnowledgeDeckPalettesLight[0]
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = palette[0].copy(alpha = if (isDark) 0.6f else 0.85f),
                            shadowElevation = 10.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth(0.86f)
                                .aspectRatio(0.9f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.4f else 0.8f),
                                    modifier = Modifier.size(72.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = sectionIconForInsightCategory(category),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else if (isGridView) {
                        KnowledgeMediaGridView(
                            previewMedia = previewMedia,
                            onOpenMedia = onOpenMedia
                        )
                    } else {
                        SwipeableMediaStack(
                            previewMedia = previewMedia,
                            activeIndex = activeIndex,
                            onIndexChange = { currentIndex = it },
                            onOpenMedia = onOpenMedia
                        )
                    }
                }

                // Numeric Page Indicator (matches Saved Library)
                if (previewMedia.isNotEmpty() && !isGridView) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.padding(top = 8.dp, bottom = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "${activeIndex + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 13.sp
                            )
                            Text(
                                text = " / ${previewMedia.size}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // 3. Lower Collapsible Drawer Sheet (matches Saved Library)
            Surface(
                shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                shadowElevation = 20.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 20.dp)
                        .animateContentSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Tappable drag handle pill to expand/collapse
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isDrawerExpanded = !isDrawerExpanded }
                            .padding(top = 12.dp, bottom = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = sectionIconForInsightCategory(category),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = insight.title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = if (isDrawerExpanded) 3 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sub = buildString {
                                append(sectionTitleForInsightCategory(category))
                                if (formattedDate.isNotBlank()) {
                                    append(" · ")
                                    append(formattedDate)
                                }
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (isDrawerExpanded) {
                        if (insight.body.isNotBlank()) {
                            Text(
                                text = insight.body,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 20.sp,
                                modifier = Modifier.clickable(enabled = onEditInsight != null) {
                                    showEditDialog = true
                                }
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (insight.relatedNodeIds.isNotEmpty()) {
                                Surface(
                                    onClick = onExploreNode,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.inverseSurface,
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Explore,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Explore node",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.inverseOnSurface
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.weight(1f))

                            if (onEditInsight != null) {
                                Surface(
                                    onClick = { showEditDialog = true },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "Correct",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }

                            Surface(
                                onClick = onTogglePin,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.PushPin,
                                        contentDescription = if (insight.isPinned) "Unpin" else "Pin",
                                        tint = if (insight.isPinned) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }

                            if (onMuteInsight != null) {
                                Surface(
                                    onClick = onMuteInsight,
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.VisibilityOff,
                                            contentDescription = "Mute",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }

                            Surface(
                                onClick = onDelete,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showEditDialog && onEditInsight != null) {
            var editedTitle by remember(insight.id) { mutableStateOf(insight.title) }
            var editedBody by remember(insight.id) { mutableStateOf(insight.body) }
            AlertDialog(
                onDismissRequest = { showEditDialog = false },
                title = { Text("Edit Verified Insight") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = editedTitle,
                            onValueChange = { editedTitle = it },
                            label = { Text("Title") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = editedBody,
                            onValueChange = { editedBody = it },
                            label = { Text("Details") },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onEditInsight(editedTitle.trim(), editedBody.trim())
                            showEditDialog = false
                        }
                    ) {
                        Text("Save Verified")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showEditDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}


@Composable
internal fun KnowledgeUnifiedInsightsScreen(
    concepts: List<KnowledgeNode>,
    syntheses: List<KnowledgeInsight>,
    nodePreviewUris: Map<String, List<String>>,
    insightPreviewUris: Map<String, List<String>>,
    mediaByUri: Map<String, MediaItem>,
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    showSynthesizeAction: Boolean,
    isSynthesizingAi: Boolean,
    statusMessage: String? = null,
    onDismissStatus: () -> Unit = {},
    onSynthesizeAi: () -> Unit,
    onConceptClick: (KnowledgeNode) -> Unit,
    onTogglePin: (String) -> Unit,
    onDeleteInsight: (String) -> Unit,
    onEditInsight: ((String, String, String) -> Unit)? = null,
    onMuteInsight: ((String) -> Unit)? = null,
    onInspectFirstNode: (KnowledgeInsight) -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    onBack: () -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var filterMode by remember { mutableIntStateOf(0) } // 0 = Insights (curated editorial), 1 = Topics
    var openedInsightId by remember { mutableStateOf<String?>(null) }

    val curatedTopics = remember(concepts) {
        concepts.sortedByDescending { KnowledgeMemoryDynamics.normalizedSalience(it.effectiveActivation()) * it.evidenceCount }.take(24)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        if (filterMode == 0) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(
                    top = statusBarTop + 74.dp,
                    bottom = navBarBottom + 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (!statusMessage.isNullOrBlank()) {
                    item(key = "insights_status_banner") {
                        Surface(
                            onClick = onDismissStatus,
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = statusMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }

                if (curatedTopics.isNotEmpty()) {
                    item(key = "insights_mode_row") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = true,
                                onClick = { filterMode = 0 },
                                label = { Text("Insights (${syntheses.size})", style = MaterialTheme.typography.labelMedium) }
                            )
                            FilterChip(
                                selected = false,
                                onClick = { filterMode = 1 },
                                label = { Text("Topics (${curatedTopics.size})", style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }
                }

                if (syntheses.isEmpty()) {
                    item(key = "insights_synthesize_prompt") {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = cardBackground,
                            border = cardBorder,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "Distill your memories into insights",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = "Synthesize turns your recurring themes, chapters, people, and places into personal narrative insights instead of raw tags.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    lineHeight = 20.sp
                                )
                                if (showSynthesizeAction) {
                                    Surface(
                                        onClick = { if (!isSynthesizingAi) onSynthesizeAi() },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.inverseSurface,
                                        modifier = Modifier.padding(top = 4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (isSynthesizingAi) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(14.dp),
                                                    strokeWidth = 2.dp,
                                                    color = MaterialTheme.colorScheme.inverseOnSurface
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Default.AutoAwesome,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                            }
                                            Text(
                                                text = if (isSynthesizingAi) "Synthesizing…" else "Synthesize Insights",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.inverseOnSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    itemsIndexed(syntheses, key = { _, ins -> "editorial_${ins.id}" }) { index, insight ->
                        val previewUris = remember(insight.id, insightPreviewUris) {
                            insightPreviewUris[insight.id].orEmpty().ifEmpty { insight.sourceUris }.distinct().take(5)
                        }
                        EditorialInsightCard(
                            insight = insight,
                            previewUris = previewUris,
                            cardBackground = cardBackground,
                            cardBorder = cardBorder,
                            onClick = { openedInsightId = insight.id },
                            onTogglePin = { onTogglePin(insight.id) }
                        )
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 20.dp),
                contentPadding = PaddingValues(
                    top = statusBarTop + 74.dp,
                    bottom = navBarBottom + 28.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(span = { GridItemSpan(2) }, key = "topics_mode_row") {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = { filterMode = 0 },
                            label = { Text("Insights (${syntheses.size})", style = MaterialTheme.typography.labelMedium) }
                        )
                        FilterChip(
                            selected = true,
                            onClick = { filterMode = 1 },
                            label = { Text("Topics (${curatedTopics.size})", style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
                itemsIndexed(curatedTopics, key = { _, node -> "con_${node.id}" }) { index, node ->
                    val previewMedia = remember(node.id, nodePreviewUris, mediaByUri) {
                        nodePreviewUris[node.id].orEmpty().mapNotNull { mediaByUri[it] }.take(6)
                    }
                    KnowledgeNodeDeckCard(
                        node = node,
                        previewMedia = previewMedia,
                        accentIndex = index,
                        onClick = { onConceptClick(node) },
                        fallbackCoverUri = nodePreviewUris[node.id]?.firstOrNull()
                    )
                }
            }
        }

        KnowledgeDetailFloatingTopBar(
            title = "Insights",
            onBack = onBack,
            trailing = if (showSynthesizeAction) {
                {
                    SynthesizePillButton(
                        isSynthesizing = isSynthesizingAi,
                        cardBorder = cardBorder,
                        onClick = onSynthesizeAi
                    )
                }
            } else null
        )

        val openedInsight = syntheses.firstOrNull { it.id == openedInsightId }
        if (openedInsight != null) {
            BackHandler { openedInsightId = null }
            val previewMedia = remember(openedInsight.id, insightPreviewUris, mediaByUri) {
                insightPreviewUris[openedInsight.id].orEmpty().mapNotNull { mediaByUri[it] }.take(16)
            }
            KnowledgeInsightStackDetailScreen(
                insight = openedInsight,
                category = openedInsight.category,
                previewMedia = previewMedia,
                pageBackground = pageBackground,
                onClose = { openedInsightId = null },
                onOpenMedia = { item ->
                    val playlist = if (previewMedia.isNotEmpty()) previewMedia else listOf(item)
                    onOpenMedia(item, playlist)
                },
                onTogglePin = { onTogglePin(openedInsight.id) },
                onExploreNode = {
                    openedInsightId = null
                    onInspectFirstNode(openedInsight)
                },
                onDelete = {
                    openedInsightId = null
                    onDeleteInsight(openedInsight.id)
                },
                onEditInsight = onEditInsight?.let { edit ->
                    { title, body -> edit(openedInsight.id, title, body) }
                },
                onMuteInsight = onMuteInsight?.let { mute ->
                    {
                        openedInsightId = null
                        mute(openedInsight.id)
                    }
                }
            )
        }
    }
}

@Composable
private fun EditorialInsightCard(
    insight: KnowledgeInsight,
    previewUris: List<String>,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onClick: () -> Unit,
    onTogglePin: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = cardBackground,
        border = cardBorder,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = when (insight.category) {
                                KnowledgeInsightCategory.AI_SYNTHESIS -> "Personal Insight"
                                KnowledgeInsightCategory.CONNECTION -> "Connection"
                                KnowledgeInsightCategory.TREND -> "Evolution"
                                KnowledgeInsightCategory.CHAPTER -> "Life Chapter"
                                KnowledgeInsightCategory.THEME -> "Recurring Pattern"
                                KnowledgeInsightCategory.NOTE -> "Note"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                IconButton(
                    onClick = onTogglePin,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = if (insight.isPinned) "Unpin" else "Pin",
                        tint = if (insight.isPinned) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Text(
                text = insight.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (insight.body.isNotBlank()) {
                Text(
                    text = insight.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 20.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (previewUris.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(previewUris, key = { it }) { uri ->
                        AsyncImage(
                            model = uri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(58.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun KnowledgePeoplePlacesScreen(
    people: List<KnowledgeNode>,
    places: List<KnowledgeNode>,
    nodePreviewUris: Map<String, List<String>>,
    mediaByUri: Map<String, MediaItem>,
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onNodeClick: (KnowledgeNode) -> Unit,
    onBack: () -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var selectedTab by remember(people.isEmpty(), places.isEmpty()) {
        mutableIntStateOf(if (people.isNotEmpty()) 0 else 1)
    }
    val activeNodes = if (selectedTab == 0) people else places

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 20.dp),
            contentPadding = PaddingValues(
                top = statusBarTop + 74.dp,
                bottom = navBarBottom + 28.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (people.isNotEmpty() && places.isNotEmpty()) {
                item(span = { GridItemSpan(2) }, key = "pp_filter_row") {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                    ) {
                        FilterChip(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            label = { Text("People (${people.size})", style = MaterialTheme.typography.labelMedium) }
                        )
                        FilterChip(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            label = { Text("Places (${places.size})", style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
            }

            if (activeNodes.isEmpty()) {
                item(span = { GridItemSpan(2) }, key = "pp_empty") {
                    EmptyKnowledgeCard(
                        title = if (selectedTab == 0) "No people yet" else "No places yet",
                        cardBackground = cardBackground,
                        cardBorder = cardBorder
                    )
                }
            } else {
                itemsIndexed(activeNodes, key = { _, node -> node.id }) { index, node ->
                    val previewMedia = remember(node.id, nodePreviewUris, mediaByUri) {
                        nodePreviewUris[node.id].orEmpty().mapNotNull { mediaByUri[it] }.take(6)
                    }
                    KnowledgeNodeDeckCard(
                        node = node,
                        previewMedia = previewMedia,
                        accentIndex = index,
                        onClick = { onNodeClick(node) },
                        fallbackCoverUri = nodePreviewUris[node.id]?.firstOrNull()
                    )
                }
            }
        }

        KnowledgeDetailFloatingTopBar(
            title = "People & Places",
            onBack = onBack
        )
    }
}

@Composable
internal fun KnowledgeTimelineDetailScreen(
    episodes: List<KnowledgeNode>,
    nodePreviewUris: Map<String, List<String>>,
    mediaByUri: Map<String, MediaItem>,
    events: List<KnowledgeEvolutionEvent>,
    people: List<KnowledgeNode> = emptyList(),
    places: List<KnowledgeNode> = emptyList(),
    concepts: List<KnowledgeNode> = emptyList(),
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onEpisodeClick: (KnowledgeNode) -> Unit,
    onEventClick: (KnowledgeEvolutionEvent) -> Unit,
    onBack: () -> Unit
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isDark = isSystemInDarkTheme()
    val sortedEpisodes = remember(episodes) {
        episodes.sortedByDescending { it.lastSeenMillis }
    }
    val lifeReflections = remember(sortedEpisodes, people, places, concepts) {
        val monthFmt = SimpleDateFormat("MMM yyyy", Locale.US)
        buildList<Triple<String, String, KnowledgeNode?>> {
            val latest = sortedEpisodes.firstOrNull()
            val peak = sortedEpisodes.maxByOrNull { it.evidenceCount }
            val earliest = sortedEpisodes.lastOrNull()
            if (latest != null) {
                val whenStr = if (latest.lastSeenMillis > 0L) " in ${monthFmt.format(Date(latest.lastSeenMillis))}" else ""
                add(
                    Triple(
                        "Current Chapter",
                        "Recently your life has revolved around ${latest.label} (${latest.evidenceCount} memories$whenStr).",
                        latest
                    )
                )
            }
            if (peak != null && peak.id != latest?.id) {
                val whenStr = if (peak.lastSeenMillis > 0L) " (${monthFmt.format(Date(peak.lastSeenMillis))})" else ""
                add(
                    Triple(
                        "Most Captured Period",
                        "${peak.label} stands out as your richest chapter$whenStr with ${peak.evidenceCount} memories.",
                        peak
                    )
                )
            }
            if (earliest != null && latest != null && earliest.id != latest.id) {
                add(
                    Triple(
                        "Your Arc Over Time",
                        "From ${earliest.label} to ${latest.label}, your timeline spans ${sortedEpisodes.size} distinct chapters.",
                        latest
                    )
                )
            }
            val topPerson = people.maxByOrNull { it.evidenceCount }
            val topPlace = places.maxByOrNull { it.evidenceCount }
            if (topPerson != null || topPlace != null) {
                val anchor = topPerson ?: topPlace!!
                val detail = buildString {
                    append("${anchor.label} appears across ${anchor.evidenceCount} memories")
                    if (topPerson != null && topPlace != null) {
                        append(", with ${topPlace.label} as your most frequent backdrop.")
                    } else {
                        append(" as a recurring anchor in your life.")
                    }
                }
                add(Triple("Recurring Anchor", detail, anchor))
            }
        }
    }
    var timelineTab by remember(sortedEpisodes.isEmpty()) {
        mutableIntStateOf(if (sortedEpisodes.isNotEmpty()) 0 else 1) // 0 = Chapters, 1 = Activity
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        if (timelineTab == 0) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 20.dp),
                contentPadding = PaddingValues(
                    top = statusBarTop + 74.dp,
                    bottom = navBarBottom + 28.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (events.isNotEmpty()) {
                    item(span = { GridItemSpan(2) }, key = "timeline_tabs_chapters") {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)
                        ) {
                            FilterChip(
                                selected = true,
                                onClick = { timelineTab = 0 },
                                label = { Text("Chapters (${sortedEpisodes.size})", style = MaterialTheme.typography.labelMedium) }
                            )
                            FilterChip(
                                selected = false,
                                onClick = { timelineTab = 1 },
                                label = { Text("Activity (${events.size})", style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }
                }
                if (lifeReflections.isNotEmpty()) {
                    item(span = { GridItemSpan(2) }, key = "timeline_life_reflections") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Life Reflections",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                itemsIndexed(lifeReflections) { _, (badge, narrative, targetNode) ->
                                    Surface(
                                        onClick = { targetNode?.let(onEpisodeClick) },
                                        enabled = targetNode != null,
                                        shape = RoundedCornerShape(20.dp),
                                        color = cardBackground,
                                        border = cardBorder,
                                        modifier = Modifier.width(268.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = badge,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = narrative,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                lineHeight = 18.sp,
                                                maxLines = 4,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (sortedEpisodes.isEmpty()) {
                    item(span = { GridItemSpan(2) }, key = "chapters_empty") {
                        EmptyKnowledgeCard(
                            title = "No chapters yet",
                            cardBackground = cardBackground,
                            cardBorder = cardBorder
                        )
                    }
                } else {
                    itemsIndexed(sortedEpisodes, key = { _, ep -> ep.id }) { index, ep ->
                        val previewMedia = remember(ep.id, nodePreviewUris, mediaByUri) {
                            nodePreviewUris[ep.id].orEmpty().mapNotNull { mediaByUri[it] }.take(6)
                        }
                        KnowledgeNodeDeckCard(
                            node = ep,
                            previewMedia = previewMedia,
                            accentIndex = index,
                            onClick = { onEpisodeClick(ep) },
                            fallbackCoverUri = nodePreviewUris[ep.id]?.firstOrNull()
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 14.dp, end = 20.dp),
                contentPadding = PaddingValues(
                    top = statusBarTop + 74.dp,
                    bottom = navBarBottom + 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (sortedEpisodes.isNotEmpty()) {
                    item(key = "timeline_tabs_activity") {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(start = 2.dp, bottom = 2.dp)
                        ) {
                            FilterChip(
                                selected = false,
                                onClick = { timelineTab = 0 },
                                label = { Text("Chapters (${sortedEpisodes.size})", style = MaterialTheme.typography.labelMedium) }
                            )
                            FilterChip(
                                selected = true,
                                onClick = { timelineTab = 1 },
                                label = { Text("Activity (${events.size})", style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }
                }
                if (events.isEmpty()) {
                    item(key = "timeline_empty") {
                        EmptyKnowledgeCard(
                            title = "No timeline events yet",
                            cardBackground = cardBackground,
                            cardBorder = cardBorder
                        )
                    }
                } else {
                    itemsIndexed(events, key = { idx, ev -> "${ev.id}_$idx" }) { index, ev ->
                        val layerColors = remember(index, isDark) {
                            val list = if (isDark) KnowledgeDeckPalettesDark else KnowledgeDeckPalettesLight
                            list[index % list.size]
                        }
                        val cardShape = RoundedCornerShape(22.dp)
                        val dateStr = remember(ev.timestampMillis) {
                            if (ev.timestampMillis > 0L) {
                                SimpleDateFormat("MMM dd, HH:mm", Locale.US).format(Date(ev.timestampMillis))
                            } else ""
                        }
                        val icon = when (ev.eventType) {
                            KnowledgeEvolutionType.CONCEPT_EMERGED -> Icons.Default.AutoAwesome
                            KnowledgeEvolutionType.CONNECTION_STRENGTHENED -> Icons.Default.Explore
                            KnowledgeEvolutionType.EPISODE_CONSOLIDATED -> Icons.Default.CalendarMonth
                            KnowledgeEvolutionType.INSIGHT_SYNTHESIZED -> Icons.Default.AutoAwesome
                            KnowledgeEvolutionType.NOTE_RECORDED -> Icons.Default.Notes
                            KnowledgeEvolutionType.USER_CORRECTION -> Icons.Default.Edit
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 6.dp, bottom = 6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .offset(x = 5.dp, y = 5.dp)
                                    .background(layerColors[0], shape = cardShape)
                                    .border(1.dp, layerColors[0].copy(alpha = 0.85f), shape = cardShape)
                            )
                            Surface(
                                onClick = { onEventClick(ev) },
                                enabled = ev.nodeId != null,
                                shape = cardShape,
                                color = MaterialTheme.colorScheme.surface,
                                tonalElevation = 2.dp,
                                shadowElevation = if (isDark) 1.dp else 2.dp,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.35f else 0.45f)
                                ),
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
                                        color = layerColors[0].copy(alpha = if (isDark) 0.85f else 0.9f),
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(14.dp))
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            text = ev.summary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (dateStr.isNotBlank()) {
                                            Text(
                                                text = dateStr,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (ev.nodeId != null) {
                                        Spacer(Modifier.width(8.dp))
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        KnowledgeDetailFloatingTopBar(
            title = "Timeline",
            onBack = onBack
        )
    }
}

@Composable
internal fun KnowledgeNodeCollectionDetailScreen(
    title: String,
    nodes: List<KnowledgeNode>,
    nodePreviewUris: Map<String, List<String>>,
    mediaByUri: Map<String, MediaItem>,
    pageBackground: Color,
    cardBackground: Color,
    cardBorder: BorderStroke,
    onNodeClick: (KnowledgeNode) -> Unit,
    onBack: () -> Unit,
    onAddNote: (() -> Unit)? = null
) {
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val extraBottom = if (onAddNote != null) 92.dp else 28.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        if (nodes.isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = statusBarTop + 76.dp,
                    bottom = navBarBottom + extraBottom
                )
            ) {
                item(key = "node_collection_empty") {
                    EmptyKnowledgeCard(
                        title = "No ${title.lowercase()} yet",
                        cardBackground = cardBackground,
                        cardBorder = cardBorder
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 20.dp),
                contentPadding = PaddingValues(
                    top = statusBarTop + 74.dp,
                    bottom = navBarBottom + extraBottom
                ),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                itemsIndexed(nodes, key = { _, node -> node.id }) { index, node ->
                    val previewMedia = remember(node.id, nodePreviewUris, mediaByUri) {
                        nodePreviewUris[node.id].orEmpty().mapNotNull { mediaByUri[it] }.take(6)
                    }
                    KnowledgeNodeDeckCard(
                        node = node,
                        previewMedia = previewMedia,
                        accentIndex = index,
                        onClick = { onNodeClick(node) },
                        fallbackCoverUri = nodePreviewUris[node.id]?.firstOrNull()
                    )
                }
            }
        }

        KnowledgeDetailFloatingTopBar(
            title = title,
            onBack = onBack
        )

        if (onAddNote != null) {
            Surface(
                onClick = onAddNote,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(16.dp)
                    .size(52.dp)
                    .testTag("knowledge_add_note_fab")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add knowledge note",
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}


@Composable
internal fun SwipeableMediaStack(
    previewMedia: List<MediaItem>,
    activeIndex: Int,
    onIndexChange: (Int) -> Unit,
    onOpenMedia: (MediaItem) -> Unit
) {
    val context = LocalContext.current
    val dragOffsetX = remember { Animatable(0f) }
    val dragOffsetY = remember { Animatable(0f) }
    LaunchedEffect(activeIndex, previewMedia.size) {
        dragOffsetX.snapTo(0f)
        dragOffsetY.snapTo(0f)
    }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density

    val maxDepth = 3
    val maxVisibleIndex = (activeIndex + maxDepth).coerceAtMost(previewMedia.size - 1)
    val dragDistance = sqrt(dragOffsetX.value * dragOffsetX.value + dragOffsetY.value * dragOffsetY.value)
    val swipeProgress = (dragDistance / 350f).coerceIn(0f, 1f)

    for (i in maxVisibleIndex downTo activeIndex) {
        val depth = i - activeIndex
        val item = previewMedia[i]

        val cardScale = when (depth) {
            0 -> 1.0f
            1 -> 0.93f + (1.0f - 0.93f) * swipeProgress
            2 -> 0.86f + (0.93f - 0.86f) * swipeProgress
            else -> 0.80f + (0.86f - 0.80f) * swipeProgress
        }
        val cardRotZ = when (depth) {
            0 -> dragOffsetX.value * 0.04f
            1 -> 3.5f * (1f - swipeProgress)
            2 -> -4.5f + (3.5f - -4.5f) * swipeProgress
            else -> 5.5f + (-4.5f - 5.5f) * swipeProgress
        }
        val cardTransX = when (depth) {
            0 -> dragOffsetX.value
            1 -> (14f * density) * (1f - swipeProgress)
            2 -> (-16f * density) + ((14f * density) - (-16f * density)) * swipeProgress
            else -> (18f * density) + ((-16f * density) - (18f * density)) * swipeProgress
        }
        val cardTransY = when (depth) {
            0 -> dragOffsetY.value
            1 -> (8f * density) * (1f - swipeProgress)
            2 -> (16f * density) + ((8f * density) - (16f * density)) * swipeProgress
            else -> (24f * density) + ((16f * density) - (24f * density)) * swipeProgress
        }
        val cardAlpha = when (depth) {
            0 -> (1f - swipeProgress * 0.25f).coerceIn(0.75f, 1f)
            else -> (0.88f + 0.12f * swipeProgress).coerceIn(0.88f, 1f)
        }
        val cardElevation = when (depth) {
            0 -> 16.dp
            1 -> 10.dp
            2 -> 6.dp
            else -> 3.dp
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                    rotationZ = cardRotZ
                    translationX = cardTransX
                    translationY = cardTransY
                    alpha = cardAlpha
                },
            contentAlignment = Alignment.Center
        ) {
            val gestureMod = if (depth == 0) {
                Modifier.pointerInput(activeIndex, previewMedia.size) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var hasMoved = false
                        var dragDeltaX = 0f
                        var dragDeltaY = 0f
                        val touchSlop = viewConfiguration.touchSlop

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUp()) {
                                change.consume()
                                break
                            }
                            val posDelta = change.positionChange()
                            if (posDelta != Offset.Zero) {
                                dragDeltaX += posDelta.x
                                dragDeltaY += posDelta.y
                                if (sqrt(dragDeltaX * dragDeltaX + dragDeltaY * dragDeltaY) > touchSlop) {
                                    hasMoved = true
                                }
                                if (hasMoved) {
                                    change.consume()
                                    scope.launch {
                                        dragOffsetX.snapTo(dragOffsetX.value + posDelta.x)
                                        dragOffsetY.snapTo(dragOffsetY.value + posDelta.y)
                                    }
                                }
                            }
                        }

                        val offsetX = dragOffsetX.value
                        val offsetY = dragOffsetY.value
                        val totalDrag = sqrt(offsetX * offsetX + offsetY * offsetY)

                        if (!hasMoved || totalDrag < 45f) {
                            onOpenMedia(item)
                        } else if ((offsetX < -140f || offsetY < -150f) && activeIndex < previewMedia.size - 1) {
                            scope.launch {
                                val exitX = if (abs(offsetX) > 20f) (if (offsetX < 0) -1300f else 1300f) else 0f
                                val exitY = if (abs(offsetY) > 20f) (if (offsetY < 0) -1300f else 1300f) else 0f
                                launch { dragOffsetX.animateTo(exitX, tween(160)) }
                                launch { dragOffsetY.animateTo(exitY, tween(160)) }
                                delay(160)
                                onIndexChange((activeIndex + 1).coerceAtMost(previewMedia.size - 1))
                                dragOffsetX.snapTo(0f)
                                dragOffsetY.snapTo(0f)
                            }
                        } else if (offsetX > 140f && activeIndex > 0) {
                            scope.launch {
                                launch { dragOffsetX.animateTo(1300f, tween(160)) }
                                delay(160)
                                onIndexChange((activeIndex - 1).coerceAtLeast(0))
                                dragOffsetX.snapTo(0f)
                                dragOffsetY.snapTo(0f)
                            }
                        } else {
                            scope.launch {
                                launch { dragOffsetX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)) }
                                launch { dragOffsetY.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)) }
                            }
                        }
                    }
                }
            } else {
                Modifier.clickable {
                    scope.launch {
                        dragOffsetX.snapTo(0f)
                        dragOffsetY.snapTo(0f)
                        onIndexChange(i)
                    }
                }
            }

            val cardShape = RoundedCornerShape(32.dp)
            val innerShape = RoundedCornerShape(24.dp)
            val itemIsGif = com.amresalehin.emregallery.data.MediaClassifier.isGif(item)
            val sharpRequest = remember(item.uri, item.isVideo, itemIsGif) {
                ThumbnailUtils.buildViewerRequest(
                    context = context,
                    uri = item.uri,
                    isVideo = item.isVideo,
                    isGif = itemIsGif
                )
            }
            Surface(
                shape = cardShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                tonalElevation = 8.dp,
                shadowElevation = cardElevation,
                border = BorderStroke(
                    width = 2.dp,
                    color = if (isSystemInDarkTheme()) {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    } else {
                        Color.White.copy(alpha = 0.95f)
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .fillMaxHeight(0.94f)
                    .clip(cardShape)
                    .then(gestureMod)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = sharpRequest,
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp)
                            .clip(innerShape)
                    )
                    if (item.isVideo) {
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.6f),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(52.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Play video",
                                    tint = Color.White,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }
                        if (item.durationMillis > 0L) {
                            val totalSecs = (item.durationMillis / 1000L).coerceAtLeast(0L)
                            val mins = totalSecs / 60L
                            val secs = totalSecs % 60L
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Black.copy(alpha = 0.72f),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(18.dp)
                            ) {
                                Text(
                                    text = String.format(Locale.US, "%d:%02d", mins, secs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KnowledgeMediaGridView(
    previewMedia: List<MediaItem>,
    onOpenMedia: (MediaItem) -> Unit
) {
    val context = LocalContext.current
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 3.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        itemsIndexed(
            items = previewMedia,
            key = { index, item -> "${item.uri}_$index" }
        ) { _, item ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onOpenMedia(item) }
            ) {
                AsyncImage(
                    model = remember(item.uri, context) {
                        ThumbnailUtils.buildThumbnailRequest(context, item.uri)
                    },
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (item.isVideo) {
                    val totalSecs = (item.durationMillis / 1000L).coerceAtLeast(0L)
                    val mins = totalSecs / 60L
                    val secs = totalSecs % 60L
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.65f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(5.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Video",
                                tint = Color.White,
                                modifier = Modifier.size(11.dp)
                            )
                            if (item.durationMillis > 0L) {
                                Text(
                                    text = String.format(Locale.US, "%d:%02d", mins, secs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun KnowledgeNodeStackDetailScreen(
    state: InspectedNodeState,
    previewMedia: List<MediaItem>,
    mediaByUri: Map<String, MediaItem>,
    mergeCandidates: List<KnowledgeNode>,
    pageBackground: Color,
    onClose: () -> Unit,
    onJumpToNode: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onRenameNode: (String, String?) -> Unit,
    onMergeInto: (String) -> Unit,
    onDeleteNode: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val node = state.node
    var isDrawerExpanded by remember(node.id) { mutableStateOf(true) }
    var isGridView by remember(node.id) { mutableStateOf(false) }
    var currentIndex by remember(node.id) { mutableIntStateOf(0) }
    var menuExpanded by remember(node.id) { mutableStateOf(false) }
    var showRenameDialog by remember(node.id) { mutableStateOf(false) }
    var showMergeDialog by remember(node.id) { mutableStateOf(false) }
    var showDeleteConfirm by remember(node.id) { mutableStateOf(false) }
    val activeIndex = currentIndex.coerceIn(0, (previewMedia.size - 1).coerceAtLeast(0))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Top bar matching Saved Library with curation overflow menu
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.size(44.dp)
                ) {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 3.dp,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.height(40.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    ) {
                        Text(
                            text = node.type.displayLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (previewMedia.isNotEmpty()) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 3.dp,
                            tonalElevation = 2.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.size(44.dp)
                        ) {
                            IconButton(onClick = { isGridView = !isGridView }) {
                                Icon(
                                    imageVector = if (isGridView) Icons.Default.Layers else Icons.Default.GridView,
                                    contentDescription = if (isGridView) "Switch to stack view" else "Switch to grid view",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Box {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 3.dp,
                            tonalElevation = 2.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.size(44.dp)
                        ) {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreHoriz,
                                    contentDescription = "More options",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(if (node.type == KnowledgeNodeType.NOTE) "Edit note" else "Rename") },
                            leadingIcon = { Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuExpanded = false
                                showRenameDialog = true
                            }
                        )
                        if (mergeCandidates.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text("Merge into…") },
                                leadingIcon = { Icon(Icons.Default.MergeType, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    showMergeDialog = true
                                }
                            )
                        }
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                leadingIcon = { Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    showDeleteConfirm = true
                                }
                            )
                        }
                    }
                }
            }

            // Upper Interactive 3D Swipeable Photo Stack
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (previewMedia.isEmpty()) {
                        val palette = if (isDark) KnowledgeDeckPalettesDark[0] else KnowledgeDeckPalettesLight[0]
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = palette[0].copy(alpha = if (isDark) 0.6f else 0.85f),
                            shadowElevation = 10.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth(0.84f)
                                .aspectRatio(0.95f)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.4f else 0.8f),
                                    modifier = Modifier.size(72.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = iconForNodeType(node.type),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else if (isGridView) {
                        KnowledgeMediaGridView(
                            previewMedia = previewMedia,
                            onOpenMedia = onOpenMedia
                        )
                    } else {
                        SwipeableMediaStack(
                            previewMedia = previewMedia,
                            activeIndex = activeIndex,
                            onIndexChange = { currentIndex = it },
                            onOpenMedia = onOpenMedia
                        )
                    }
                }

                if (previewMedia.isNotEmpty() && !isGridView) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.padding(top = 8.dp, bottom = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "${activeIndex + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 13.sp
                            )
                            Text(
                                text = " / ${previewMedia.size}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }

            // Lower Collapsible Drawer Sheet with Grounded Claims, Related Insights & Connected Nodes
            Surface(
                shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                shadowElevation = 20.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 20.dp)
                        .animateContentSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isDrawerExpanded = !isDrawerExpanded }
                            .padding(top = 12.dp, bottom = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = iconForNodeType(node.type),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = node.label,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = if (isDrawerExpanded) 2 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${node.evidenceCount} ${if (node.evidenceCount == 1) "memory" else "memories"} · ${state.neighbors.size} links",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (isDrawerExpanded) {
                        var showEvidenceDetails by remember(node.id) { mutableStateOf(false) }
                        val narrativeInsight = remember(node, state.neighbors) {
                            val monthFmt = SimpleDateFormat("MMM yyyy", Locale.US)
                            val linkedPeople = state.neighbors.filter { it.node.type == KnowledgeNodeType.PERSON }
                                .map { it.node.label }.distinct().take(3)
                            val linkedPlaces = state.neighbors.filter { it.node.type == KnowledgeNodeType.PLACE }
                                .map { it.node.label }.distinct().take(2)
                            val linkedChapters = state.neighbors.filter { it.node.type == KnowledgeNodeType.EPISODE }
                                .map { it.node.label }.distinct().take(2)
                            val linkedThemes = state.neighbors.filter { it.node.type == KnowledgeNodeType.CONCEPT }
                                .map { it.node.label }.distinct().take(3)
                            buildString {
                                if (node.summary.isNotBlank()) {
                                    append(node.summary.trim())
                                    if (!node.summary.trim().endsWith(".")) append(".")
                                    append(" ")
                                }
                                val spanText = when {
                                    node.firstSeenMillis > 0L && node.lastSeenMillis > node.firstSeenMillis + 86_400_000L * 20 ->
                                        "Spans from ${monthFmt.format(Date(node.firstSeenMillis))} to ${monthFmt.format(Date(node.lastSeenMillis))}"
                                    node.lastSeenMillis > 0L ->
                                        "Most active around ${monthFmt.format(Date(node.lastSeenMillis))}"
                                    else -> null
                                }
                                if (spanText != null) {
                                    append("$spanText across ${node.evidenceCount} ${if (node.evidenceCount == 1) "memory" else "memories"}.")
                                }
                                if (linkedPeople.isNotEmpty()) {
                                    append(" Closely shared with ${linkedPeople.joinToString(", ")}.")
                                }
                                if (linkedPlaces.isNotEmpty()) {
                                    append(" Anchored in ${linkedPlaces.joinToString(" and ")}.")
                                }
                                if (linkedChapters.isNotEmpty()) {
                                    append(" Part of ${linkedChapters.joinToString(" & ")}.")
                                } else if (linkedThemes.isNotEmpty()) {
                                    append(" Frequently intertwines with ${linkedThemes.joinToString(", ")}.")
                                }
                            }.trim()
                        }

                        if (narrativeInsight.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "Story & Pattern",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Text(
                                        text = narrativeInsight,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        lineHeight = 20.sp
                                    )
                                }
                            }
                        }

                        if (state.relatedInsights.isNotEmpty()) {
                            Text(
                                text = "Key takeaways",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            state.relatedInsights.take(3).forEach { ins ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = ins.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (ins.body.isNotBlank()) {
                                            Text(
                                                text = ins.body,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                lineHeight = 18.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (state.neighbors.isNotEmpty()) {
                            Text(
                                text = "Connected threads",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(state.neighbors.take(12), key = { it.node.id }) { conn ->
                                    Surface(
                                        onClick = { onJumpToNode(conn.node.id) },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = iconForNodeType(conn.node.type),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = conn.node.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (state.groundedClaims.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { showEvidenceDetails = !showEvidenceDetails }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Supporting moments (${state.groundedClaims.size})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Icon(
                                    imageVector = if (showEvidenceDetails) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            if (showEvidenceDetails) {
                                val momentDateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.US) }
                                state.groundedClaims.take(5).forEach { gc ->
                                    val sourceMedia = mediaByUri[gc.claim.mediaUri]
                                    Surface(
                                        onClick = {
                                            sourceMedia?.let { media ->
                                                val bbox = gc.evidence?.bboxJson
                                                if (!bbox.isNullOrBlank()) {
                                                    KnowledgeEvidenceHighlightBus.requestHighlight(
                                                        mediaUri = media.uri,
                                                        bboxJson = bbox,
                                                        quote = gc.evidence.quote.ifBlank { gc.claim.claimText }
                                                    )
                                                } else {
                                                    KnowledgeEvidenceHighlightBus.clear()
                                                }
                                                onOpenMedia(media)
                                            }
                                        },
                                        enabled = sourceMedia != null,
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text(
                                                    text = gc.claim.claimText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                if (sourceMedia != null && sourceMedia.dateTakenMillis > 0L) {
                                                    Text(
                                                        text = momentDateFmt.format(Date(sourceMedia.dateTakenMillis)),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                            if (sourceMedia != null) {
                                                Icon(
                                                    imageVector = Icons.Default.ChevronRight,
                                                    contentDescription = "Open moment",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRenameDialog) {
        var editedLabel by remember(node.id) { mutableStateOf(node.label) }
        var editedSummary by remember(node.id) { mutableStateOf(node.summary) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text(if (node.type == KnowledgeNodeType.NOTE) "Edit Note" else "Rename ${node.type.displayLabel.removeSuffix("s")}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = editedLabel,
                        onValueChange = { editedLabel = it },
                        label = { Text(if (node.type == KnowledgeNodeType.NOTE) "Title" else "Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = editedSummary,
                        onValueChange = { editedSummary = it },
                        label = { Text(if (node.type == KnowledgeNodeType.NOTE) "Note" else "Summary") },
                        minLines = 2,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameNode(editedLabel, editedSummary)
                        showRenameDialog = false
                    },
                    enabled = editedLabel.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showMergeDialog) {
        AlertDialog(
            onDismissRequest = { showMergeDialog = false },
            title = { Text("Merge \"${node.label}\" into…") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(mergeCandidates, key = { it.id }) { candidate ->
                        Surface(
                            onClick = {
                                showMergeDialog = false
                                onMergeInto(candidate.id)
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = candidate.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${candidate.evidenceCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showMergeDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete \"${node.label}\"?") },
            text = { Text("This removes the entry and its graph links without affecting your photos.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteNode()
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

