package com.amresalehin.emre.gallery.albums

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.gallery.home.HomeSlideSelectionController
import com.amresalehin.emre.gallery.home.rememberSlideSelectionTargetModifier

@Composable
fun CollectionBrowserSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    onBack: () -> Unit,
    onOpenViewOptions: () -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    optionsIcon: ImageVector = Icons.Outlined.Tune,
    onAdd: (() -> Unit)? = null,
    addDescription: String = "Add photos",
    onAiCreate: (() -> Unit)? = null,
    aiCreateDescription: String = "AI create album"
) {
    val textColor = MaterialTheme.colorScheme.onSurface
    val secondaryColor = MaterialTheme.colorScheme.onSurfaceVariant
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusInputAndShowKeyboard: () -> Unit = {
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }
    Surface(
        modifier = modifier.fillMaxWidth().height(52.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    onBack()
                },
                modifier = Modifier.size(44.dp).testTag("collection_media_back")
            ) {
                Icon(Icons.Outlined.ArrowBack, contentDescription = "Back", tint = textColor, modifier = Modifier.size(20.dp))
            }
            Icon(
                Icons.Outlined.Search,
                contentDescription = null,
                tint = secondaryColor,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = focusInputAndShowKeyboard
                    )
                    .padding(start = 2.dp, end = 8.dp)
                    .size(20.dp)
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = focusInputAndShowKeyboard
                    ),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxSize().focusRequester(focusRequester).testTag("collection_media_search"),
                    textStyle = TextStyle(color = textColor, fontSize = 15.sp, fontWeight = FontWeight.Normal),
                    singleLine = true,
                    cursorBrush = SolidColor(textColor),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        }
                    ),
                    decorationBox = { innerTextField ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    placeholder,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                                    color = secondaryColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            innerTextField()
                        }
                    }
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(40.dp).testTag("collection_media_clear")) {
                    Icon(Icons.Outlined.Close, contentDescription = "Clear search", tint = secondaryColor, modifier = Modifier.size(18.dp))
                }
            }
            IconButton(onClick = onOpenViewOptions, modifier = Modifier.size(40.dp).testTag("collection_media_view_options")) {
                Icon(optionsIcon, contentDescription = "View, sort and group options", tint = textColor, modifier = Modifier.size(20.dp))
            }
            if (onAiCreate != null) {
                IconButton(onClick = onAiCreate, modifier = Modifier.size(40.dp).testTag("collection_media_ai_create")) {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = aiCreateDescription, tint = textColor, modifier = Modifier.size(20.dp))
                }
            }
            if (onAdd != null) {
                IconButton(onClick = onAdd, modifier = Modifier.size(40.dp).testTag("collection_media_add")) {
                    Icon(Icons.Outlined.Add, contentDescription = addDescription, tint = textColor, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CollectionMediaListRow(
    item: MediaItem,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    dragSelectionController: HomeSlideSelectionController? = null
) {
    val context = LocalContext.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(rememberSlideSelectionTargetModifier(item, dragSelectionController))
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (dragSelectionController == null) {
                    Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                } else {
                    Modifier
                }
            )
            .testTag("collection_media_row_" + item.id),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = remember(item.uri, context) {
                    ThumbnailUtils.buildThumbnailRequest(context, item.uri)
                },
                contentDescription = item.name,
                modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    item.relativePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
            if (selected) {
                Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.onSurface)
            } else if (item.isVideo) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = "Video", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}


@Composable
fun BoxScope.CollectionBackToTopButton(
    visible: Boolean,
    onClick: () -> Unit,
    bottomPadding: androidx.compose.ui.unit.Dp = 16.dp
) {
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = bottomPadding),
        enter = fadeIn(tween(160)) + scaleIn(tween(160)),
        exit = fadeOut(tween(120)) + scaleOut(tween(120))
    ) {
        SmallFloatingActionButton(
            onClick = onClick,
            shape = CircleShape,
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = 0.dp,
                pressedElevation = 0.dp,
                focusedElevation = 0.dp,
                hoveredElevation = 0.dp
            ),
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowUp,
                contentDescription = "Back to top"
            )
        }
    }
}

data class CatalogueSelectionAction(
    val label: String,
    val icon: ImageVector,
    val isDestructive: Boolean = false,
    val testTag: String? = null,
    val onClick: () -> Unit
)

@Composable
fun CollectionSelectionTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onToggleSelectAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag("collection_selection_top_bar"),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(44.dp)
                    .testTag("collection_selection_close")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Clear selection",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = "$selectedCount selected",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp).basicMarquee(iterations = Int.MAX_VALUE)
            )
            IconButton(
                onClick = onToggleSelectAll,
                modifier = Modifier
                    .size(44.dp)
                    .testTag("collection_selection_toggle_all")
            ) {
                Icon(
                    imageVector = if (allSelected) Icons.Outlined.Deselect else Icons.Outlined.SelectAll,
                    contentDescription = if (allSelected) "Deselect all" else "Select all",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun CollectionSelectionActionBar(
    actions: List<CatalogueSelectionAction>,
    modifier: Modifier = Modifier
) {
    if (actions.isEmpty()) return
    val useScrollable = actions.size > 4
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("collection_selection_action_bar")
    ) {
        val rowModifier = if (useScrollable) {
            Modifier
                .fillMaxSize()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp)
        } else {
            Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp)
        }
        Row(
            modifier = rowModifier,
            horizontalArrangement = if (useScrollable) Arrangement.spacedBy(4.dp) else Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            actions.forEach { action ->
                val tint = if (action.isDestructive) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                val itemModifier = (if (useScrollable) Modifier.widthIn(min = 76.dp) else Modifier.weight(1f))
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
                    .then(if (action.testTag != null) Modifier.testTag(action.testTag) else Modifier)
                Surface(
                    onClick = action.onClick,
                    shape = RoundedCornerShape(20.dp),
                    color = androidx.compose.ui.graphics.Color.Transparent,
                    modifier = itemModifier
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = action.label,
                            tint = tint,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = tint,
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

@Composable
fun CatalogueSelectionBadge(
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.78f)
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.5.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.inverseSurface
            } else {
                MaterialTheme.colorScheme.outline
            }
        ),
        modifier = modifier.size(22.dp)
    ) {
        if (selected) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}
