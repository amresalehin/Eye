package com.amresalehin.emre.gallery.albums

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.CustomAlbum
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.core.preferences.hasDuplicateCustomAlbumPath
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.people.ui.IndexingCardAction
import com.amresalehin.emre.people.ui.IndexingCardActionButton
import com.amresalehin.emre.people.ui.IndexingCardActionButtonGrid
import com.amresalehin.emre.search.MediaTypeFilter
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAlbumCreatorSheet(
    presetParent: String = "",
    targetAlbum: CustomAlbum? = null,
    allMedia: List<MediaItem>,
    existingAlbums: List<CustomAlbum>,
    customTagsMap: Map<String, Set<String>>,
    customPeopleMap: Map<String, Set<String>>,
    favourites: Set<String>,
    onDismiss: () -> Unit,
    onCreateAlbum: (
        name: String,
        parentPath: String,
        selectedUris: List<String>,
        aiDescription: String,
        autoSync: Boolean,
        rejectedUris: Set<String>,
        strictnessKey: String
    ) -> Unit,
    onUpdateSmartAlbum: (
        albumId: String,
        aiDescription: String,
        autoSync: Boolean,
        newUrisToAdd: List<String>,
        rejectedUris: Set<String>,
        strictnessKey: String
    ) -> Unit = { _, _, _, _, _, _ -> }
) {
    val isSyncMode = targetAlbum != null
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember(context) { AiAlbumCreatorEngine(context.applicationContext) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var prompt by remember(targetAlbum?.id) { mutableStateOf(targetAlbum?.aiDescription.orEmpty()) }
    var isCurating by remember { mutableStateOf(false) }
    var isLoadingSuggestions by remember { mutableStateOf(!isSyncMode) }
    var suggestions by remember { mutableStateOf<List<AiAlbumSuggestion>>(emptyList()) }

    var albumName by remember(targetAlbum?.id) { mutableStateOf(targetAlbum?.name.orEmpty()) }
    var parentPath by remember(targetAlbum?.id) { mutableStateOf(targetAlbum?.parentPath ?: presetParent) }
    var autoSync by remember(targetAlbum?.id) { mutableStateOf(targetAlbum?.autoSync ?: false) }
    var strictness by remember(targetAlbum?.id) {
        mutableStateOf(AiAlbumStrictness.fromKey(targetAlbum?.matchStrictness))
    }
    var verifyWithLlm by remember(targetAlbum?.id) { mutableStateOf(false) }
    var showParentDropdown by remember { mutableStateOf(false) }

    var rawCuratedItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var refineOptions by remember { mutableStateOf(AiAlbumRefineOptions()) }
    var selectedUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var statusSummary by remember { mutableStateOf<String?>(null) }
    var hasCurated by remember { mutableStateOf(false) }

    val visibleItems = remember(rawCuratedItems, refineOptions, favourites, targetAlbum) {
        val refined = AiAlbumCreatorEngine.applyRefinements(rawCuratedItems, refineOptions, favourites)
        if (targetAlbum != null) {
            // In Magic Wand mode, surface newly discovered items first
            val existing = targetAlbum.mediaUris
            val newItems = refined.filter { it.uri !in existing }
            val alreadyIn = refined.filter { it.uri in existing }
            newItems + alreadyIn
        } else {
            refined
        }
    }

    val isDuplicate = remember(albumName, parentPath, existingAlbums, isSyncMode) {
        !isSyncMode && albumName.isNotBlank() && hasDuplicateCustomAlbumPath(existingAlbums, albumName, parentPath)
    }

    fun runPromptCuration(
        inputPrompt: String = prompt,
        activeStrictness: AiAlbumStrictness = strictness,
        activeVerifyWithLlm: Boolean = verifyWithLlm
    ) {
        val trimmed = inputPrompt.trim()
        if ((trimmed.isBlank() && targetAlbum?.mediaUris.isNullOrEmpty()) || isCurating) return
        scope.launch {
            isCurating = true
            statusSummary = null
            val result = engine.curateFromPrompt(
                prompt = trimmed,
                media = allMedia,
                existingAlbums = existingAlbums,
                customTagsMap = customTagsMap,
                customPeopleMap = customPeopleMap,
                favourites = favourites,
                strictness = activeStrictness,
                positiveExemplarUris = targetAlbum?.mediaUris.orEmpty(),
                negativeExemplarUris = targetAlbum?.excludedUris.orEmpty(),
                verifyWithLlm = activeVerifyWithLlm
            )
            if (!isSyncMode) {
                albumName = result.plan.albumName
                if (presetParent.isBlank() && result.plan.parentPath.isNotBlank()) {
                    parentPath = result.plan.parentPath
                }
            }
            refineOptions = refineOptions.copy(
                mediaType = result.plan.mediaType,
                favoritesOnly = result.plan.favoritesOnly
            )
            rawCuratedItems = result.matchedItems
            val refined = AiAlbumCreatorEngine.applyRefinements(result.matchedItems, refineOptions, favourites)
            selectedUris = if (targetAlbum != null) {
                refined.asSequence()
                    .map { it.uri }
                    .filter { it !in targetAlbum.mediaUris }
                    .toCollection(LinkedHashSet())
            } else {
                refined.mapTo(LinkedHashSet()) { it.uri }
            }
            statusSummary = if (targetAlbum != null) {
                val newCount = refined.count { it.uri !in targetAlbum.mediaUris }
                "$newCount new · ${refined.size} matched"
            } else {
                result.summary
            }
            hasCurated = true
            isCurating = false
        }
    }

    LaunchedEffect(allMedia, existingAlbums, targetAlbum?.id) {
        if (targetAlbum != null) {
            isLoadingSuggestions = false
            if (targetAlbum.aiDescription.isNotBlank()) {
                runPromptCuration(targetAlbum.aiDescription)
            }
        } else {
            isLoadingSuggestions = true
            suggestions = engine.discoverSuggestions(
                media = allMedia,
                existingAlbums = existingAlbums
            )
            isLoadingSuggestions = false
        }
    }

    fun applySuggestion(suggestion: AiAlbumSuggestion) {
        albumName = suggestion.title
        prompt = suggestion.title
        rawCuratedItems = suggestion.mediaItems
        refineOptions = AiAlbumRefineOptions()
        selectedUris = suggestion.mediaItems.mapTo(LinkedHashSet()) { it.uri }
        statusSummary = "${suggestion.reason} · ${formatItemCount(suggestion.itemCount)}"
        hasCurated = true
    }

    fun updateRefine(transform: (AiAlbumRefineOptions) -> AiAlbumRefineOptions) {
        val next = transform(refineOptions)
        refineOptions = next
        val nextVisible = AiAlbumCreatorEngine.applyRefinements(rawCuratedItems, next, favourites)
        val visibleSet = nextVisible.mapTo(HashSet(nextVisible.size * 2)) { it.uri }
        selectedUris = selectedUris.filterTo(LinkedHashSet()) { it in visibleSet }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp)
                .testTag("ai_album_creator_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = if (targetAlbum != null) "Smart Match · ${targetAlbum.name}" else "AI Album",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .weight(1f)
                        .basicMarquee(iterations = Int.MAX_VALUE)
                )
            }

            // Prompt bar + Curate / Match button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EmreTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    placeholder = {
                        Text(if (isSyncMode) "Describe what belongs here…" else "Describe an album…")
                    },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_album_prompt_field")
                )
                if (isCurating) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .height(40.dp)
                            .width(96.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else {
                    IndexingCardActionButton(
                        label = if (isSyncMode) "Match" else "Curate",
                        leadingIcon = Icons.Outlined.AutoAwesome,
                        enabled = prompt.isNotBlank(),
                        onClick = { runPromptCuration() },
                        testTag = "ai_album_curate_button",
                        modifier = Modifier.width(96.dp)
                    )
                }
            }

            // Instant AI suggestions strip (creation mode before curating)
            if (!isSyncMode && !hasCurated) {
                if (isLoadingSuggestions) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (suggestions.isNotEmpty()) {
                    Text(
                        text = "Suggested",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(vertical = 2.dp)
                    ) {
                        items(suggestions, key = { it.id }) { suggestion ->
                            AiSuggestionCard(
                                suggestion = suggestion,
                                onClick = { applySuggestion(suggestion) }
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Describe people, places, dates, or moments to build an album.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                    )
                }
            }

            // Curated Review Stage
            if (hasCurated || isSyncMode) {
                if (!isSyncMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EmreTextField(
                            value = albumName,
                            onValueChange = { albumName = it },
                            label = { Text("Album Name") },
                            singleLine = true,
                            isError = isDuplicate,
                            supportingText = if (isDuplicate) {
                                { Text("Album already exists here.") }
                            } else null,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ai_album_name_field")
                        )

                        if (existingAlbums.isNotEmpty()) {
                            Box {
                                IndexingCardActionButton(
                                    label = if (parentPath.isBlank()) "Root" else parentPath,
                                    leadingIcon = Icons.Outlined.Folder,
                                    onClick = { showParentDropdown = true },
                                    modifier = Modifier.width(104.dp)
                                )
                                DropdownMenu(
                                    expanded = showParentDropdown,
                                    onDismissRequest = { showParentDropdown = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Root level") },
                                        onClick = {
                                            parentPath = ""
                                            showParentDropdown = false
                                        }
                                    )
                                    existingAlbums.forEach { album ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = album.fullPath,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                            },
                                            onClick = {
                                                parentPath = album.fullPath
                                                showParentDropdown = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Auto-sync smart rule toggle (Shots Studio style)
                if (prompt.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Auto-sync new matches",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(
                            checked = autoSync,
                            onCheckedChange = { autoSync = it }
                        )
                    }
                }

                // Quick monochrome refinement & accuracy pills
                if (rawCuratedItems.isNotEmpty() || hasCurated) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        item {
                            RefinePill(
                                label = "Match: ${strictness.label}",
                                selected = strictness == AiAlbumStrictness.STRICT,
                                onClick = {
                                    val nextStrict = strictness.next()
                                    strictness = nextStrict
                                    if (prompt.isNotBlank() || !targetAlbum?.mediaUris.isNullOrEmpty()) {
                                        runPromptCuration(prompt, nextStrict, verifyWithLlm)
                                    }
                                }
                            )
                        }
                        item {
                            RefinePill(
                                label = "AI Verify",
                                selected = verifyWithLlm,
                                onClick = {
                                    val nextVerify = !verifyWithLlm
                                    verifyWithLlm = nextVerify
                                    if (prompt.isNotBlank()) {
                                        runPromptCuration(prompt, strictness, nextVerify)
                                    }
                                }
                            )
                        }
                        item {
                            RefinePill(
                                label = "No screenshots",
                                selected = refineOptions.excludeScreenshots,
                                onClick = { updateRefine { it.copy(excludeScreenshots = !it.excludeScreenshots) } }
                            )
                        }
                        item {
                            RefinePill(
                                label = "No bursts",
                                selected = refineOptions.deduplicateBursts,
                                onClick = { updateRefine { it.copy(deduplicateBursts = !it.deduplicateBursts) } }
                            )
                        }
                        item {
                            RefinePill(
                                label = "Photos",
                                selected = refineOptions.mediaType == MediaTypeFilter.PHOTOS,
                                onClick = {
                                    updateRefine {
                                        it.copy(
                                            mediaType = if (it.mediaType == MediaTypeFilter.PHOTOS) MediaTypeFilter.ALL else MediaTypeFilter.PHOTOS
                                        )
                                    }
                                }
                            )
                        }
                        item {
                            RefinePill(
                                label = "Videos",
                                selected = refineOptions.mediaType == MediaTypeFilter.VIDEOS,
                                onClick = {
                                    updateRefine {
                                        it.copy(
                                            mediaType = if (it.mediaType == MediaTypeFilter.VIDEOS) MediaTypeFilter.ALL else MediaTypeFilter.VIDEOS
                                        )
                                    }
                                }
                            )
                        }
                        item {
                            RefinePill(
                                label = "Favourites",
                                selected = refineOptions.favoritesOnly,
                                onClick = { updateRefine { it.copy(favoritesOnly = !it.favoritesOnly) } }
                            )
                        }
                        item {
                            RefinePill(
                                label = "Timeline",
                                selected = refineOptions.chronologicalSort,
                                onClick = { updateRefine { it.copy(chronologicalSort = !it.chronologicalSort) } }
                            )
                        }
                    }
                }

                // Selection count & select-all/clear toggle
                if (hasCurated) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = buildString {
                                append("${selectedUris.size} / ${visibleItems.size} selected")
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
                        if (visibleItems.isNotEmpty()) {
                            val selectableUris = if (targetAlbum != null) {
                                visibleItems.map { it.uri }.filter { it !in targetAlbum.mediaUris }
                            } else {
                                visibleItems.map { it.uri }
                            }
                            val allSelected = selectableUris.isNotEmpty() && selectedUris.size == selectableUris.size
                            if (selectableUris.isNotEmpty()) {
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    onClick = {
                                        selectedUris = if (allSelected) {
                                            emptySet()
                                        } else {
                                            selectableUris.toCollection(LinkedHashSet())
                                        }
                                    },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Text(
                                        text = if (allSelected) "Clear" else "Select all",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (visibleItems.isEmpty()) {
                        Text(
                            text = "No matching items found. Try adjusting filters or description.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp)
                        )
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp)
                        ) {
                            items(visibleItems, key = { it.uri }) { item ->
                                val alreadyInAlbum = targetAlbum != null && item.uri in targetAlbum.mediaUris
                                val isSelected = item.uri in selectedUris
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !alreadyInAlbum) {
                                            selectedUris = if (isSelected) {
                                                selectedUris - item.uri
                                            } else {
                                                selectedUris + item.uri
                                            }
                                        }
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
                                                .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.24f))
                                        )
                                        Icon(
                                            imageVector = Icons.Outlined.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.inverseOnSurface,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(5.dp)
                                                .size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (targetAlbum != null) {
                    IndexingCardActionButtonGrid(
                        title = null,
                        actions = listOf(
                            IndexingCardAction(
                                label = "Close",
                                leadingIcon = Icons.Outlined.Close,
                                onClick = onDismiss
                            ),
                            IndexingCardAction(
                                label = if (selectedUris.isNotEmpty()) "Add (${selectedUris.size})" else "Save Rule",
                                leadingIcon = Icons.Outlined.Add,
                                enabled = prompt.isNotBlank() || selectedUris.isNotEmpty(),
                                onClick = {
                                    val orderedUris = visibleItems
                                        .asSequence()
                                        .map { it.uri }
                                        .filter { it in selectedUris && it !in targetAlbum.mediaUris }
                                        .toList()
                                    val rejectedUris = visibleItems
                                        .asSequence()
                                        .map { it.uri }
                                        .filter { it !in selectedUris && it !in targetAlbum.mediaUris }
                                        .toSet()
                                    onUpdateSmartAlbum(
                                        targetAlbum.id,
                                        prompt.trim(),
                                        autoSync,
                                        orderedUris,
                                        rejectedUris,
                                        strictness.key
                                    )
                                },
                                testTag = "ai_album_confirm_sync"
                            )
                        )
                    )
                } else {
                    IndexingCardActionButtonGrid(
                        title = null,
                        actions = listOf(
                            IndexingCardAction(
                                label = "Reset",
                                leadingIcon = Icons.Outlined.Refresh,
                                onClick = {
                                    hasCurated = false
                                    rawCuratedItems = emptyList()
                                    selectedUris = emptySet()
                                    statusSummary = null
                                    albumName = ""
                                    refineOptions = AiAlbumRefineOptions()
                                }
                            ),
                            IndexingCardAction(
                                label = if (selectedUris.isNotEmpty()) "Create (${selectedUris.size})" else "Create",
                                leadingIcon = Icons.Outlined.Add,
                                enabled = albumName.isNotBlank() && !isDuplicate && (selectedUris.isNotEmpty() || (autoSync && prompt.isNotBlank())),
                                onClick = {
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
                                    onCreateAlbum(
                                        albumName.trim(),
                                        parentPath,
                                        orderedUris,
                                        prompt.trim(),
                                        autoSync,
                                        rejectedUris,
                                        strictness.key
                                    )
                                },
                                testTag = "ai_album_confirm_create"
                            )
                        )
                    )
                }
            } else {
                IndexingCardActionButton(
                    label = "Close",
                    leadingIcon = Icons.Outlined.Close,
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun RefinePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.inverseOnSurface
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun AiSuggestionCard(
    suggestion: AiAlbumSuggestion,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.width(148.dp)
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val previews = suggestion.previewItems
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .clip(RoundedCornerShape(10.dp)),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    SuggestionThumbCell(previews.getOrNull(0), context, Modifier.weight(1f).fillMaxSize())
                    SuggestionThumbCell(previews.getOrNull(1), context, Modifier.weight(1f).fillMaxSize())
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    SuggestionThumbCell(previews.getOrNull(2), context, Modifier.weight(1f).fillMaxSize())
                    SuggestionThumbCell(previews.getOrNull(3), context, Modifier.weight(1f).fillMaxSize())
                }
            }

            Text(
                text = suggestion.title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
            Text(
                text = "${suggestion.reason} · ${suggestion.itemCount}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
private fun SuggestionThumbCell(
    item: MediaItem?,
    context: android.content.Context,
    modifier: Modifier = Modifier
) {
    if (item != null) {
        AsyncImage(
            model = remember(item.uri, context) {
                ThumbnailUtils.buildThumbnailRequest(context, item.uri)
            },
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
        )
    }
}
