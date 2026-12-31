package com.amresalehin.emre.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.media.SimilarMediaMatch
import com.amresalehin.emre.core.media.ThumbnailUtils
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.outlined.Check
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.amresalehin.emre.navigation.HomeSelectionToolbar
import com.amresalehin.emre.navigation.HomeSelectionTopBar

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReverseImageSearchResultsContent(
    queryImageUri: String,
    matches: List<SimilarMediaMatch>,
    isSearching: Boolean,
    gridColumns: Int,
    onChangeImage: () -> Unit,
    onClear: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit,
    isDark: Boolean,
    onShareSelected: (List<MediaItem>) -> Unit = {},
    onMoveSelectedToLocked: (List<MediaItem>) -> Unit = {},
    onMoveSelectedToBin: (List<MediaItem>) -> Unit = {},
    onAddSelectedToAlbum: (List<MediaItem>) -> Unit = {}
) {
    val context = LocalContext.current
    val textColor = searchPrimaryTextColor(isDark)
    val secondaryText = searchSecondaryTextColor(isDark)
    val cardSurface = searchCardSurfaceColor(isDark)
    val dividerColor = searchDividerColor(isDark)
    val methodLabel = matches.firstOrNull()?.method
    var selectedUris by remember(queryImageUri) { mutableStateOf<Set<String>>(emptySet()) }
    val isSelectionMode = selectedUris.isNotEmpty()
    val matchItems = remember(matches) { matches.map { it.item } }

    BackHandler(enabled = isSelectionMode) {
        selectedUris = emptySet()
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("reverse_image_search_results"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = cardSurface,
            border = BorderStroke(1.dp, dividerColor),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AsyncImage(
                    model = ThumbnailUtils.buildThumbnailRequest(context, queryImageUri, 160, 160),
                    contentDescription = "Query image",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isSearching) "Searching similar photos…" else "Similar photos",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when {
                        isSearching -> "Comparing visual embeddings & colour"
                        matches.isEmpty() -> "No matches"
                        methodLabel != null -> "${matches.size} ${if (matches.size == 1) "match" else "matches"} · $methodLabel"
                        else -> "${matches.size} ${if (matches.size == 1) "match" else "matches"}"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onChangeImage)
                        .testTag("reverse_image_change_button")
                ) {
                    Text(
                        text = "Change",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }

                IconButton(
                    onClick = onClear,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("reverse_image_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear image search",
                        tint = secondaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        when {
            isSearching -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = textColor,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            matches.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 24.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = cardSurface,
                            modifier = Modifier.size(52.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.Image,
                                    contentDescription = null,
                                    tint = secondaryText,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                        Text(
                            text = "No similar photos found",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = textColor,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(gridColumns.coerceIn(2, 5)),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(bottom = if (isSelectionMode) 96.dp else 24.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    items(matches, key = { it.item.uri }) { match ->
                        val pct = (match.similarity * 100f).roundToInt().coerceIn(1, 100)
                        val isSelected = match.item.uri in selectedUris
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(cardSurface)
                                .then(
                                    if (isSelected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(10.dp))
                                    else Modifier
                                )
                                .combinedClickable(
                                    onClick = {
                                        if (isSelectionMode) {
                                            selectedUris = if (isSelected) selectedUris - match.item.uri else selectedUris + match.item.uri
                                        } else {
                                            onOpenMedia(match.item, matchItems)
                                        }
                                    },
                                    onLongClick = {
                                        selectedUris = if (isSelected) selectedUris - match.item.uri else selectedUris + match.item.uri
                                    }
                                )
                        ) {
                            AsyncImage(
                                model = ThumbnailUtils.buildThumbnailRequest(
                                    context = context,
                                    uri = match.item.uri,
                                    widthPx = 320,
                                    heightPx = 320,
                                    cacheVersion = ThumbnailUtils.thumbnailVersionToken(match.item)
                                ),
                                contentDescription = match.item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Black.copy(alpha = 0.62f),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(6.dp)
                            ) {
                                Text(
                                    text = "$pct%",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

        AnimatedVisibility(
            visible = isSelectionMode,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = 4.dp, vertical = 6.dp)
        ) {
            HomeSelectionTopBar(
                selectedCount = selectedUris.size,
                allSelected = matchItems.isNotEmpty() && selectedUris.size == matchItems.size,
                onClose = { selectedUris = emptySet() },
                onSelectAllToggle = {
                    selectedUris = if (selectedUris.size == matchItems.size) emptySet() else matchItems.map { it.uri }.toSet()
                }
            )
        }

        AnimatedVisibility(
            visible = isSelectionMode,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
            exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 4.dp, vertical = 12.dp)
        ) {
            HomeSelectionToolbar(
                onShare = { onShareSelected(matchItems.filter { it.uri in selectedUris }) },
                onMoveToLocked = {
                    val targets = matchItems.filter { it.uri in selectedUris }
                    selectedUris = emptySet()
                    onMoveSelectedToLocked(targets)
                },
                onMoveToBin = {
                    val targets = matchItems.filter { it.uri in selectedUris }
                    selectedUris = emptySet()
                    onMoveSelectedToBin(targets)
                },
                onAddToAlbum = {
                    val targets = matchItems.filter { it.uri in selectedUris }
                    selectedUris = emptySet()
                    onAddSelectedToAlbum(targets)
                }
            )
        }
    }
}
