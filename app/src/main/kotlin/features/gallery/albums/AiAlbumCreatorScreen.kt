package com.amresalehin.emre.gallery.albums

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.core.ui.EmreMicIcon
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.core.ui.rememberVoiceInputController
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.core.preferences.hasDuplicateCustomAlbumPath
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.search.MediaTypeFilter
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Immutable
data class AiAlbumCreatorRequest(
    val presetParent: String = "",
    val targetAlbum: CustomAlbum? = null
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AiAlbumCreatorScreen(
    presetParent: String = "",
    targetAlbum: CustomAlbum? = null,
    allMedia: List<MediaItem>,
    existingAlbums: List<CustomAlbum>,
    customTagsMap: Map<String, Set<String>>,
    customPeopleMap: Map<String, Set<String>>,
    favourites: Set<String> = emptySet(),
    onBack: () -> Unit,
    onOpenMedia: ((MediaItem, List<MediaItem>) -> Unit)? = null,
    onCreateAlbum: (
        name: String,
        parentPath: String,
        selectedUris: List<String>,
        aiDescription: String,
        autoSync: Boolean,
        rejectedUris: Set<String>,
        matchStrictness: String
    ) -> Unit,
    onUpdateSmartAlbum: (
        albumId: String,
        aiDescription: String,
        autoSync: Boolean,
        newUrisToAdd: List<String>,
        rejectedUris: Set<String>,
        matchStrictness: String
    ) -> Unit = { _, _, _, _, _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val hapticFeedback = LocalHapticFeedback.current
    val engine = remember(context) { AiAlbumCreatorEngine(context.applicationContext) }
    val isSyncMode = targetAlbum != null

    var prompt by remember(targetAlbum?.id) { mutableStateOf(targetAlbum?.aiDescription.orEmpty()) }
    var albumName by remember(targetAlbum?.id) { mutableStateOf(targetAlbum?.name.orEmpty()) }
    var parentPath by remember(presetParent, targetAlbum?.id) {
        mutableStateOf(targetAlbum?.parentPath ?: presetParent)
    }
    var autoSync by remember(targetAlbum?.id) {
        mutableStateOf(targetAlbum?.autoSync ?: true)
    }
    var strictness by remember(targetAlbum?.id) {
        mutableStateOf(AiAlbumStrictness.fromKey(targetAlbum?.matchStrictness))
    }
    var verifyWithLlm by remember(targetAlbum?.id) { mutableStateOf(false) }

    var suggestions by remember { mutableStateOf<List<AiAlbumSuggestion>>(emptyList()) }
    var isLoadingSuggestions by remember { mutableStateOf(!isSyncMode) }
    var suggestionRefreshNonce by remember { mutableIntStateOf(0) }

    var isCurating by remember { mutableStateOf(false) }
    var hasCurated by remember { mutableStateOf(false) }
    var rawCuratedItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var refineOptions by remember { mutableStateOf(AiAlbumRefineOptions()) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var statusSummary by remember { mutableStateOf<String?>(null) }
    var curationJob by remember { mutableStateOf<Job?>(null) }

    var showOptionsSheet by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }

    val gridState = rememberLazyGridState()

    val visibleItems = remember(rawCuratedItems, refineOptions, favourites) {
        AiAlbumCreatorEngine.applyRefinements(rawCuratedItems, refineOptions, favourites)
    }

    val isDuplicate = remember(albumName, parentPath, existingAlbums, isSyncMode) {
        if (isSyncMode) false
        else hasDuplicateCustomAlbumPath(existingAlbums, albumName, parentPath)
    }

    val hasNonDefaultOptions = remember(strictness, verifyWithLlm, refineOptions, parentPath, presetParent) {
        strictness != AiAlbumStrictness.BALANCED ||
            verifyWithLlm ||
            refineOptions != AiAlbumRefineOptions() ||
            parentPath != presetParent
    }

    fun runPromptCuration(
        customPrompt: String = prompt,
        activeStrictness: AiAlbumStrictness = strictness,
        activeVerify: Boolean = verifyWithLlm
    ) {
        val trimmed = customPrompt.trim()
        val seedUris = targetAlbum?.mediaUris.orEmpty()
        if (trimmed.isBlank() && seedUris.isEmpty()) return
        focusManager.clearFocus()
        keyboardController?.hide()
        curationJob?.cancel()
        isCurating = true
        statusSummary = null
        curationJob = scope.launch {
            val result = engine.curateFromPrompt(
                prompt = trimmed,
                media = allMedia,
                existingAlbums = existingAlbums,
                customTagsMap = customTagsMap,
                customPeopleMap = customPeopleMap,
                favourites = favourites,
                strictness = activeStrictness,
                positiveExemplarUris = seedUris.toSet(),
                negativeExemplarUris = targetAlbum?.excludedUris.orEmpty(),
                verifyWithLlm = activeVerify
            )
            isCurating = false
            hasCurated = true
            rawCuratedItems = result.matchedItems
            val refined = AiAlbumCreatorEngine.applyRefinements(result.matchedItems, refineOptions, favourites)
            val existingSet = targetAlbum?.mediaUris.orEmpty().toSet()
            selectedUris = refined.asSequence()
                .map { it.uri }
                .filter { it !in existingSet }
                .toCollection(LinkedHashSet())
            if (!isSyncMode && albumName.isBlank()) {
                albumName = result.plan.albumName
            }
            statusSummary = buildList {
                if (activeStrictness != AiAlbumStrictness.BALANCED) add(activeStrictness.label)
                if (result.usedLlmJudge) add("AI verified")
                if (result.usedReranker) add("Reranked")
            }.joinToString(" · ").ifBlank { null }
        }
    }

    LaunchedEffect(allMedia.size, isSyncMode, suggestionRefreshNonce) {
        if (isSyncMode) {
            isLoadingSuggestions = false
            if (prompt.isNotBlank() || !targetAlbum?.mediaUris.isNullOrEmpty()) {
                runPromptCuration(prompt)
            }
        } else {
            isLoadingSuggestions = true
            suggestions = engine.discoverSuggestions(media = allMedia, existingAlbums = existingAlbums)
            isLoadingSuggestions = false
        }
    }

    fun applySuggestion(suggestion: AiAlbumSuggestion) {
        prompt = suggestion.title
        albumName = suggestion.title
        refineOptions = AiAlbumRefineOptions()
        rawCuratedItems = suggestion.mediaItems
        selectedUris = suggestion.mediaItems.mapTo(LinkedHashSet()) { it.uri }
        hasCurated = true
        statusSummary = null
    }

    fun updateRefine(transform: (AiAlbumRefineOptions) -> AiAlbumRefineOptions) {
        val next = transform(refineOptions)
        refineOptions = next
        val nextVisible = AiAlbumCreatorEngine.applyRefinements(rawCuratedItems, next, favourites)
        val visibleSet = nextVisible.mapTo(HashSet(nextVisible.size * 2)) { it.uri }
        selectedUris = selectedUris.filterTo(LinkedHashSet()) { it in visibleSet }
    }

    val selectableUris = remember(visibleItems, targetAlbum) {
        if (targetAlbum != null) {
            val existing = targetAlbum.mediaUris.toSet()
            visibleItems.map { it.uri }.filter { it !in existing }
        } else {
            visibleItems.map { it.uri }
        }
    }
    val allSelected = selectableUris.isNotEmpty() && selectedUris.size == selectableUris.size

    fun toggleSelectAll() {
        selectedUris = if (allSelected) {
            emptySet()
        } else {
            selectableUris.toCollection(LinkedHashSet())
        }
    }

    fun submitSyncUpdate() {
        val album = targetAlbum ?: return
        val existingSet = album.mediaUris.toSet()
        val orderedUris = visibleItems
            .asSequence()
            .map { it.uri }
            .filter { it in selectedUris && it !in existingSet }
            .toList()
        val rejectedUris = visibleItems
            .asSequence()
            .map { it.uri }
            .filter { it !in selectedUris && it !in existingSet }
            .toSet()
        onUpdateSmartAlbum(
            album.id,
            prompt.trim(),
            autoSync,
            orderedUris,
            rejectedUris,
            strictness.key
        )
    }

    fun submitCreateAlbum() {
        val orderedUris = visibleItems
            .asSequence()
            .map { it.uri }
            .filter { it in selectedUris }
            .toList()
        val rejectedUris = visibleItems
            .asSequence()
            .map { it.uri }
            .filter { it !in selectedUris }
            .toSet()
        showCreateDialog = false
        onCreateAlbum(
            albumName.trim(),
            parentPath,
            orderedUris,
            prompt.trim(),
            autoSync,
            rejectedUris,
            strictness.key
        )
    }

    val showBackToTop by remember(gridState) {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 12 || gridState.firstVisibleItemScrollOffset > 1200
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("ai_album_creator_screen")
    ) {
        // Main Full-Bleed Content Layer (maximized real estate for photo grid)
        if (!hasCurated && !isSyncMode) {
            if (isLoadingSuggestions) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (suggestions.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("ai_album_suggestions_list"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 104.dp,
                        bottom = 112.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "suggestions_header") {
                        Text(
                            text = "Suggested",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                    items(suggestions, key = { it.id }) { suggestion ->
                        AiAlbumSuggestionRowCard(
                            suggestion = suggestion,
                            onClick = { applySuggestion(suggestion) }
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = "Describe an album",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            if (visibleItems.isEmpty() && !isCurating) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No matching items",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(3),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        contentPadding = PaddingValues(
                            start = 2.dp,
                            end = 2.dp,
                            top = 104.dp,
                            bottom = 112.dp
                        ),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("ai_album_results_grid")
                    ) {
                        // Single slim scrollable metadata strip — scrolls away with the grid
                        item(key = "grid_meta_strip", span = { GridItemSpan(3) }) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = buildString {
                                        append("${selectedUris.size} / ${visibleItems.size}")
                                        if (!statusSummary.isNullOrBlank()) {
                                            append(" · ")
                                            append(statusSummary)
                                        }
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .weight(1f)
                                        .basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                if (albumName.isNotBlank() && !isSyncMode) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = albumName,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .clickable { showCreateDialog = true }
                                            .basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                        }

                        items(visibleItems, key = { it.uri }) { item ->
                            val alreadyInAlbum = targetAlbum != null && item.uri in targetAlbum.mediaUris
                            val isSelected = item.uri in selectedUris
                            Box(
                                modifier = Modifier
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(4.dp))
                                    .combinedClickable(
                                        enabled = !alreadyInAlbum,
                                        onClick = {
                                            selectedUris = if (isSelected) {
                                                selectedUris - item.uri
                                            } else {
                                                selectedUris + item.uri
                                            }
                                        },
                                        onLongClick = {
                                            if (onOpenMedia != null) {
                                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                                onOpenMedia(item, visibleItems)
                                            }
                                        }
                                    )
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
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(4.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f))
                                            .padding(2.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.PlayArrow,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.surface,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                                if (alreadyInAlbum) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Added",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.surface
                                        )
                                    }
                                } else if (isSelected) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.20f))
                                    )
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.inverseSurface,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(5.dp)
                                            .size(20.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Outlined.Check,
                                                contentDescription = "Selected",
                                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HomeFastGridScrollbar(
                        gridState = gridState,
                        thumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    )

                    CollectionBackToTopButton(
                        visible = showBackToTop,
                        bottomPadding = 96.dp,
                        onClick = { scope.launch { gridState.scrollToItem(0) } }
                    )
                }
            }
        }

        // Top Soft Gradient Scrim behind Floating Pill Top Bar
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(108.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.background.copy(alpha = 0.96f),
                            MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                            Color.Transparent
                        )
                    )
                )
        )

        // Floating Pill Top Bar (matching VisualFloatingTopBar & CollectionBrowserSearchBar)
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AiAlbumFloatingTopBar(
                prompt = prompt,
                placeholder = if (isSyncMode) {
                    "Smart match · ${targetAlbum?.name.orEmpty()}"
                } else {
                    "Describe an album…"
                },
                isCurating = isCurating,
                hasActiveOptions = hasNonDefaultOptions,
                onBack = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    onBack()
                },
                onPromptChange = { prompt = it },
                onSubmit = { runPromptCuration() },
                onOpenOptions = { showOptionsSheet = true }
            )

            if (isCurating) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(2.dp),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // Bottom Soft Gradient Scrim behind Floating Bottom Bar
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(104.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                            MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                        )
                    )
                )
        )

        // Matching Floating Bottom Bar (identical shell & item geometry to FloatingNavigationBar)
        val bottomActions = remember(
            hasCurated,
            isSyncMode,
            isCurating,
            prompt,
            selectedUris.size,
            selectableUris.size,
            allSelected,
            hasNonDefaultOptions
        ) {
            if (!hasCurated && !isSyncMode) {
                listOf(
                    AiAlbumBottomAction(
                        label = "Options",
                        icon = Icons.Outlined.Tune,
                        highlighted = hasNonDefaultOptions,
                        enabled = true,
                        testTag = "ai_album_options_button",
                        onClick = { showOptionsSheet = true }
                    ),
                    AiAlbumBottomAction(
                        label = "Refresh",
                        icon = Icons.Outlined.Refresh,
                        highlighted = false,
                        enabled = !isLoadingSuggestions,
                        testTag = "ai_album_refresh_button",
                        onClick = { suggestionRefreshNonce += 1 }
                    ),
                    AiAlbumBottomAction(
                        label = "Curate",
                        icon = Icons.Outlined.AutoAwesome,
                        highlighted = prompt.isNotBlank() && !isCurating,
                        enabled = prompt.isNotBlank() && !isCurating,
                        testTag = "ai_album_curate_button",
                        onClick = { runPromptCuration() }
                    )
                )
            } else if (isSyncMode) {
                val canSave = prompt.isNotBlank() || selectedUris.isNotEmpty()
                listOf(
                    AiAlbumBottomAction(
                        label = if (allSelected) "Clear" else "Select all",
                        icon = if (allSelected) Icons.Outlined.Deselect else Icons.Outlined.SelectAll,
                        highlighted = false,
                        enabled = selectableUris.isNotEmpty(),
                        testTag = "ai_album_select_all_button",
                        onClick = { toggleSelectAll() }
                    ),
                    AiAlbumBottomAction(
                        label = "Options",
                        icon = Icons.Outlined.Tune,
                        highlighted = hasNonDefaultOptions,
                        enabled = true,
                        testTag = "ai_album_options_button",
                        onClick = { showOptionsSheet = true }
                    ),
                    AiAlbumBottomAction(
                        label = "Match",
                        icon = Icons.Outlined.AutoAwesome,
                        highlighted = false,
                        enabled = !isCurating && (prompt.isNotBlank() || !targetAlbum?.mediaUris.isNullOrEmpty()),
                        testTag = "ai_album_curate_button",
                        onClick = { runPromptCuration() }
                    ),
                    AiAlbumBottomAction(
                        label = if (selectedUris.isNotEmpty()) "Add (${selectedUris.size})" else "Save",
                        icon = Icons.Outlined.Check,
                        highlighted = canSave,
                        enabled = canSave,
                        testTag = "ai_album_confirm_sync",
                        onClick = { submitSyncUpdate() }
                    )
                )
            } else {
                val canCreate = selectedUris.isNotEmpty() || (autoSync && prompt.isNotBlank())
                listOf(
                    AiAlbumBottomAction(
                        label = if (allSelected) "Clear" else "Select all",
                        icon = if (allSelected) Icons.Outlined.Deselect else Icons.Outlined.SelectAll,
                        highlighted = false,
                        enabled = selectableUris.isNotEmpty(),
                        testTag = "ai_album_select_all_button",
                        onClick = { toggleSelectAll() }
                    ),
                    AiAlbumBottomAction(
                        label = "Options",
                        icon = Icons.Outlined.Tune,
                        highlighted = hasNonDefaultOptions,
                        enabled = true,
                        testTag = "ai_album_options_button",
                        onClick = { showOptionsSheet = true }
                    ),
                    AiAlbumBottomAction(
                        label = "Reset",
                        icon = Icons.Outlined.Refresh,
                        highlighted = false,
                        enabled = true,
                        testTag = "ai_album_reset_button",
                        onClick = {
                            hasCurated = false
                            rawCuratedItems = emptyList()
                            selectedUris = emptySet()
                            statusSummary = null
                            albumName = ""
                            refineOptions = AiAlbumRefineOptions()
                        }
                    ),
                    AiAlbumBottomAction(
                        label = if (selectedUris.isNotEmpty()) "Create (${selectedUris.size})" else "Create",
                        icon = Icons.Outlined.Add,
                        highlighted = canCreate,
                        enabled = canCreate,
                        testTag = "ai_album_confirm_create",
                        onClick = {
                            if (albumName.isBlank()) {
                                albumName = AiAlbumCreatorEngine.deriveFallbackAlbumTitle(prompt)
                            }
                            showCreateDialog = true
                        }
                    )
                )
            }
        }

        AiAlbumFloatingBottomBar(
            actions = bottomActions,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }

    if (showOptionsSheet) {
        AiAlbumOptionsSheet(
            strictness = strictness,
            verifyWithLlm = verifyWithLlm,
            autoSync = autoSync,
            refineOptions = refineOptions,
            isSyncMode = isSyncMode,
            parentPath = parentPath,
            existingAlbums = existingAlbums,
            onSelectStrictness = { next ->
                strictness = next
                if (hasCurated && (prompt.isNotBlank() || !targetAlbum?.mediaUris.isNullOrEmpty())) {
                    runPromptCuration(prompt, next, verifyWithLlm)
                }
            },
            onToggleVerify = { next ->
                verifyWithLlm = next
                if (hasCurated && prompt.isNotBlank()) {
                    runPromptCuration(prompt, strictness, next)
                }
            },
            onToggleAutoSync = { autoSync = it },
            onUpdateRefine = { updateRefine(it) },
            onSelectParent = { parentPath = it },
            onDismiss = { showOptionsSheet = false }
        )
    }

    if (showCreateDialog && !isSyncMode) {
        AiAlbumSaveDialog(
            albumName = albumName,
            isDuplicate = isDuplicate,
            selectedCount = selectedUris.size,
            autoSync = autoSync,
            canSubmit = albumName.isNotBlank() && !isDuplicate && (selectedUris.isNotEmpty() || (autoSync && prompt.isNotBlank())),
            onNameChange = { albumName = it },
            onToggleAutoSync = { autoSync = it },
            onDismiss = { showCreateDialog = false },
            onConfirm = { submitCreateAlbum() }
        )
    }
}

@Composable
private fun AiAlbumFloatingTopBar(
    prompt: String,
    placeholder: String,
    isCurating: Boolean,
    hasActiveOptions: Boolean,
    onBack: () -> Unit,
    onPromptChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onOpenOptions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val voiceController = rememberVoiceInputController(
        onPartialResult = { partial -> onPromptChange(partial) },
        onFinalResult = { finalText ->
            onPromptChange(finalText)
            if (finalText.isNotBlank()) onSubmit()
        },
        onError = {}
    )

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .testTag("ai_album_floating_top_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (prompt.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = prompt,
                    onValueChange = onPromptChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_album_prompt_field")
                )
            }

            if (prompt.isNotEmpty()) {
                IconButton(
                    onClick = { onPromptChange("") },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Clear",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                IconButton(
                    onClick = voiceController.toggleListening,
                    modifier = Modifier.size(40.dp)
                ) {
                    if (voiceController.isTranscribing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        Icon(
                            imageVector = EmreMicIcon,
                            contentDescription = if (voiceController.isListening) "Stop listening" else "Voice search",
                            tint = if (voiceController.isListening) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            if (isCurating) {
                Box(
                    modifier = Modifier.size(40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            } else if (prompt.isNotBlank()) {
                IconButton(
                    onClick = onSubmit,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = "Curate",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Box(modifier = Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                IconButton(
                    onClick = onOpenOptions,
                    modifier = Modifier.size(42.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Options",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (hasActiveOptions) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 10.dp, end = 9.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurface)
                    )
                }
            }
        }
    }
}

private data class AiAlbumBottomAction(
    val label: String,
    val icon: ImageVector,
    val highlighted: Boolean,
    val enabled: Boolean,
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
private fun AiAlbumFloatingBottomBar(
    actions: List<AiAlbumBottomAction>,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .height(64.dp)
            .testTag("ai_album_floating_bottom_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            actions.forEach { action ->
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val pillWidth by animateDpAsState(
                    targetValue = if (action.highlighted) 52.dp else 36.dp,
                    animationSpec = snap(),
                    label = "ai_album_nav_pill_width"
                )
                val pillColor by animateColorAsState(
                    targetValue = if (action.highlighted) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        Color.Transparent
                    },
                    animationSpec = snap(),
                    label = "ai_album_nav_pill_color"
                )
                val contentAlpha = if (action.enabled) 1f else 0.38f
                val iconTint = (if (action.highlighted) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }).copy(alpha = contentAlpha)
                val labelColor = (if (action.highlighted) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }).copy(alpha = contentAlpha)
                val scale by animateFloatAsState(
                    targetValue = if (isPressed && action.enabled) 0.94f else 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    ),
                    label = "ai_album_nav_item_press"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            enabled = action.enabled,
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = action.onClick
                        )
                        .padding(vertical = 4.dp)
                        .testTag(action.testTag),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = pillColor,
                            modifier = Modifier
                                .height(30.dp)
                                .width(pillWidth)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = action.icon,
                                    contentDescription = action.label,
                                    tint = iconTint,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (action.highlighted) FontWeight.Bold else FontWeight.Medium,
                            color = labelColor,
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
private fun AiAlbumSuggestionRowCard(
    suggestion: AiAlbumSuggestion,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val previews = remember(suggestion.mediaItems) { suggestion.previewItems.take(3) }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.height(52.dp)
            ) {
                previews.forEach { item ->
                    AsyncImage(
                        model = remember(item.uri, context) {
                            ThumbnailUtils.buildThumbnailRequest(context, item.uri)
                        },
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = suggestion.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Text(
                    text = "${suggestion.itemCount} items",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AiAlbumOptionsSheet(
    strictness: AiAlbumStrictness,
    verifyWithLlm: Boolean,
    autoSync: Boolean,
    refineOptions: AiAlbumRefineOptions,
    isSyncMode: Boolean,
    parentPath: String,
    existingAlbums: List<CustomAlbum>,
    onSelectStrictness: (AiAlbumStrictness) -> Unit,
    onToggleVerify: (Boolean) -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onUpdateRefine: ((AiAlbumRefineOptions) -> AiAlbumRefineOptions) -> Unit,
    onSelectParent: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Accuracy & Sync card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Accuracy",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FileToolScrollableChoicePillRow(
                        options = AiAlbumStrictness.entries,
                        selectedOption = strictness,
                        labelFor = { it.label },
                        onSelect = onSelectStrictness
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "AI verify",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(checked = verifyWithLlm, onCheckedChange = onToggleVerify)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Auto-sync",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(checked = autoSync, onCheckedChange = onToggleAutoSync)
                    }
                }
            }

            // Filters card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Filters",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AiAlbumChoicePill(
                            label = "No screenshots",
                            selected = refineOptions.excludeScreenshots,
                            onClick = { onUpdateRefine { it.copy(excludeScreenshots = !it.excludeScreenshots) } }
                        )
                        AiAlbumChoicePill(
                            label = "No bursts",
                            selected = refineOptions.deduplicateBursts,
                            onClick = { onUpdateRefine { it.copy(deduplicateBursts = !it.deduplicateBursts) } }
                        )
                        AiAlbumChoicePill(
                            label = "Photos",
                            selected = refineOptions.mediaType == MediaTypeFilter.PHOTOS,
                            onClick = {
                                onUpdateRefine {
                                    it.copy(
                                        mediaType = if (it.mediaType == MediaTypeFilter.PHOTOS) MediaTypeFilter.ALL else MediaTypeFilter.PHOTOS
                                    )
                                }
                            }
                        )
                        AiAlbumChoicePill(
                            label = "Videos",
                            selected = refineOptions.mediaType == MediaTypeFilter.VIDEOS,
                            onClick = {
                                onUpdateRefine {
                                    it.copy(
                                        mediaType = if (it.mediaType == MediaTypeFilter.VIDEOS) MediaTypeFilter.ALL else MediaTypeFilter.VIDEOS
                                    )
                                }
                            }
                        )
                        AiAlbumChoicePill(
                            label = "Favourites",
                            selected = refineOptions.favoritesOnly,
                            onClick = { onUpdateRefine { it.copy(favoritesOnly = !it.favoritesOnly) } }
                        )
                        AiAlbumChoicePill(
                            label = "Timeline",
                            selected = refineOptions.chronologicalSort,
                            onClick = { onUpdateRefine { it.copy(chronologicalSort = !it.chronologicalSort) } }
                        )
                    }
                }
            }

            // Location card (create mode only)
            if (!isSyncMode && existingAlbums.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Location",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val folderOptions = remember(existingAlbums) {
                            listOf("") + existingAlbums.map { it.fullPath }.distinct()
                        }
                        FileToolScrollableChoicePillRow(
                            options = folderOptions,
                            selectedOption = parentPath,
                            labelFor = { if (it.isBlank()) "Root" else it },
                            onSelect = onSelectParent
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AiAlbumSaveDialog(
    albumName: String,
    isDuplicate: Boolean,
    selectedCount: Int,
    autoSync: Boolean,
    canSubmit: Boolean,
    onNameChange: (String) -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "New Album",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                EmreTextField(
                    value = albumName,
                    onValueChange = onNameChange,
                    label = { Text("Name") },
                    singleLine = true,
                    isError = isDuplicate,
                    supportingText = if (isDuplicate) {
                        { Text("Album already exists") }
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_album_name_field")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Auto-sync",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Switch(checked = autoSync, onCheckedChange = onToggleAutoSync)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AiAlbumChoicePill(
                        label = "Cancel",
                        selected = false,
                        onClick = onDismiss
                    )
                    Spacer(Modifier.width(8.dp))
                    AiAlbumChoicePill(
                        label = if (selectedCount > 0) "Create ($selectedCount)" else "Create",
                        selected = true,
                        enabled = canSubmit,
                        onClick = onConfirm
                    )
                }
            }
        }
    }
}

@Composable
private fun AiAlbumChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.inverseOnSurface
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = containerColor.copy(alpha = if (enabled) 1f else 0.4f)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor.copy(alpha = if (enabled) 1f else 0.5f),
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}
