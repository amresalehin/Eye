package com.amresalehin.emregallery.ui

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image as ComposeImage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.Coil
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.face.FaceStoreEvents
import androidx.compose.ui.draw.alpha
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.face.FaceProcessingCoordinator
import com.amresalehin.emregallery.face.PersonSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.preferences.hasDuplicateCustomAlbumPath
import com.amresalehin.emregallery.data.MediaItem

@OptIn(ExperimentalMaterial3Api::class, kotlinx.coroutines.FlowPreview::class)
@Composable
fun AlbumsScreen(
    media: List<MediaItem>,
    favourites: Set<String>,
    hidden: Set<String>,
    inBin: Set<String>,
    archive: Set<String>,
    customAlbums: List<CustomAlbum>,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onFilter: (String) -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onCreateAlbumClick: (parentPreset: String) -> Unit,
    onDeleteAlbum: (String) -> Unit,
    onRenameAlbum: (String, String) -> Unit,
    onOpenPerson: ((String) -> Unit)? = null,
    onOpenBrowser: (() -> Unit)? = null,
    onOpenAlbum: ((CustomAlbum) -> Unit)? = null,
    lockedVaultCount: Int = 0,
    isVisible: Boolean = true,
    hiddenFolders: Set<String> = emptySet(),
    listState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
    onOpenMediaList: ((MediaItem, List<MediaItem>) -> Unit)? = null,
    onOpenSearchFilter: ((com.amresalehin.emregallery.data.SearchFilterState, String) -> Unit)? = null,
    onOpenAskEmre: (() -> Unit)? = null,
    onOpenIndexingStatus: (() -> Unit)? = null,
    onOpenFiles: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val isProcessingActive by FaceProcessingCoordinator.isProcessingActive.collectAsStateWithLifecycle()
    val rawActiveEngineId by remember(context) {
        FaceRecognitionSettings.activeEngineFlow(context)
    }.collectAsStateWithLifecycle()
    val selectedEngineId = if (rawActiveEngineId == com.amresalehin.emregallery.face.EnteFaceConstants.ENGINE_ID) {
        com.amresalehin.emregallery.face.EnteFaceConstants.ENGINE_ID
    } else {
        com.amresalehin.emregallery.face.BuffaloLFaceEngine.ENGINE_ID
    }
    val restoreVersion by com.amresalehin.emregallery.backup.BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val faceStore = remember(context, restoreVersion) { FaceClusterStore.getInstance(context.applicationContext) }
    var detectedPeople by remember(selectedEngineId, restoreVersion) {
        mutableStateOf(faceStore.getCachedVisiblePeople(selectedEngineId).orEmpty())
    }
    var savedStackCount by remember { mutableIntStateOf(0) }
    var albumMediaData by remember { mutableStateOf(AlbumsScreenMediaData()) }
    var albumToRename by remember { mutableStateOf<CustomAlbum?>(null) }
    var renameText by remember { mutableStateOf("") }
    var albumToDelete by remember { mutableStateOf<CustomAlbum?>(null) }
    val pullRefreshState = rememberPullToRefreshState()
    val prefsRepo = remember(context) { com.amresalehin.emregallery.data.PreferencesRepository.getInstance(context.applicationContext) }
    val pinnedFolders by prefsRepo.pinnedFolders.collectAsStateWithLifecycle(initialValue = emptySet())
    val pinnedAlbums by prefsRepo.pinnedAlbums.collectAsStateWithLifecycle(initialValue = emptySet())
    val pinScope = rememberCoroutineScope()
    val orderedCustomAlbums = remember(customAlbums, pinnedAlbums) {
        if (pinnedAlbums.isEmpty()) customAlbums
        else customAlbums.sortedByDescending { it.id in pinnedAlbums }
    }

    var lastAppliedFaceVersion by remember(selectedEngineId, restoreVersion) { mutableLongStateOf(-1L) }

    // Keep Discovery's People card as lightweight as Album/Folder cards: read only the cached
    // visible people summary list off-thread without scanning the full media library or personMediaIndex.
    LaunchedEffect(isVisible, selectedEngineId, restoreVersion) {
        if (!isVisible) return@LaunchedEffect
        fun prewarmPeopleAvatars(people: List<PersonSummary>) {
            val appCtx = context.applicationContext
            val imageLoader = Coil.imageLoader(appCtx)
            people.take(10).forEach { person ->
                val uri = (person.portraitUri ?: person.sampleUri)?.takeIf { it.isNotBlank() } ?: return@forEach
                val faceIndex = person.portraitFaceIndex ?: return@forEach
                val engine = person.engineId.ifBlank { selectedEngineId }
                if (!ThumbnailUtils.isFaceThumbnailInMemoryCache(appCtx, uri, faceIndex, engine)) {
                    imageLoader.enqueue(
                        ThumbnailUtils.buildFaceThumbnailRequest(
                            context = appCtx,
                            mediaUri = uri,
                            faceIndex = faceIndex,
                            engineId = engine,
                            bounds = person.portraitBounds
                        )
                    )
                }
            }
        }
        suspend fun refreshPeople() {
            val v = FaceStoreEvents.currentVersion()
            val resolved = withContext(Dispatchers.IO) {
                faceStore.loadVisiblePeopleCached(engineId = selectedEngineId)
            }
            detectedPeople = resolved
            prewarmPeopleAvatars(resolved)
            lastAppliedFaceVersion = v
        }
        val currentVersion = FaceStoreEvents.currentVersion()
        val cachedPeople = faceStore.getCachedVisiblePeople(selectedEngineId)
        if (cachedPeople != null) {
            if (detectedPeople != cachedPeople) {
                detectedPeople = cachedPeople
            }
            prewarmPeopleAvatars(cachedPeople)
            if (faceStore.isVisiblePeopleCacheFresh(selectedEngineId)) {
                lastAppliedFaceVersion = currentVersion
            }
        }
        kotlinx.coroutines.coroutineScope {
            launch {
                FaceStoreEvents.versionFlow
                    .debounce(150L)
                    .collectLatest { version ->
                        if (version != lastAppliedFaceVersion) {
                            refreshPeople()
                        }
                    }
            }
            if (lastAppliedFaceVersion != currentVersion ||
                !faceStore.isVisiblePeopleCacheFresh(selectedEngineId)
            ) {
                refreshPeople()
            }
        }
    }

    // MediaInboxRepository parses persisted JSON in its constructor. Create it on IO rather
    // than blocking the Albums screen's first composition just to display the Inbox count.
    LaunchedEffect(isVisible, context) {
        if (!isVisible) return@LaunchedEffect
        val repository = withContext(Dispatchers.IO) {
            com.amresalehin.emregallery.data.MediaInboxRepository.getInstance(context.applicationContext)
        }
        savedStackCount = repository.stacks.value.size
        repository.stacks.collect { stacks -> savedStackCount = stacks.size }
    }

    // Filter, group and build album collage previews in one background pass. Folder cards retain
    // only their count and four preview rows instead of copying the entire folder contents.
    LaunchedEffect(media, hidden, inBin, archive, favourites, customAlbums, hiddenFolders, isVisible) {
        if (!isVisible) return@LaunchedEffect
        albumMediaData = withContext(Dispatchers.Default) {
            buildAlbumsScreenMediaData(
                media = media,
                hidden = hidden,
                inBin = inBin,
                archive = archive,
                customAlbums = customAlbums,
                hiddenFolders = hiddenFolders,
                favourites = favourites
            )
        }
    }

    LaunchedEffect(isVisible, listState) {
        if (!isVisible) {
            UiResponsivenessCoordinator.setUiBusy("albums_scroll", false)
            return@LaunchedEffect
        }
        snapshotFlow { listState.isScrollInProgress }
            .collect { UiResponsivenessCoordinator.setUiBusy("albums_scroll", it) }
    }
    DisposableEffect(Unit) {
        onDispose { UiResponsivenessCoordinator.setUiBusy("albums_scroll", false) }
    }

    // Albums is retained by the app host to preserve navigation state. Do not keep the
    // expensive lazy content composed while the user is on another destination.
    if (!isVisible) return

    val folders = albumMediaData.folders
    val favouritesCount = albumMediaData.favouritesCount
    val binCount = albumMediaData.binCount
    val hiddenCount = lockedVaultCount + albumMediaData.legacyHiddenCount
    val archiveCount = albumMediaData.archiveCount
    val activeAlbumToRename = albumToRename
    if (activeAlbumToRename != null) {
        val isDuplicateRename = remember(renameText, activeAlbumToRename, customAlbums) {
            hasDuplicateCustomAlbumPath(
                albums = customAlbums,
                name = renameText,
                parentPath = activeAlbumToRename.parentPath,
                excludingAlbumId = activeAlbumToRename.id
            )
        }
        AlertDialog(
            onDismissRequest = { albumToRename = null },
            title = { Text("Rename album") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("New album name") },
                    singleLine = true,
                    isError = isDuplicateRename,
                    supportingText = if (isDuplicateRename) {
                        { Text("An album with this name already exists here.") }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val album = albumToRename ?: activeAlbumToRename
                        if (renameText.isNotBlank() && !isDuplicateRename) {
                            onRenameAlbum(album.id, renameText.trim())
                        }
                        albumToRename = null
                    },
                    enabled = renameText.isNotBlank() && !isDuplicateRename
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { albumToRename = null }) { Text("Cancel") }
            }
        )
    }

    val activeAlbumToDelete = albumToDelete
    if (activeAlbumToDelete != null) {
        AlertDialog(
            onDismissRequest = { albumToDelete = null },
            title = { Text("Delete album?") },
            text = {
                Text(
                    "Delete \"${activeAlbumToDelete.name}\"? Photos and videos on your device won't be deleted."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteAlbum(activeAlbumToDelete.id)
                        albumToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { albumToDelete = null }) { Text("Cancel") }
            }
        )
    }

    var discoverLayoutConfig by remember(context) {
        mutableStateOf(DiscoverLayoutPrefs.load(context))
    }
    var showCustomizeDiscoverDialog by remember { mutableStateOf(false) }
    var discoverShuffleSeed by remember { mutableIntStateOf(0) }
    var discoverStats by remember { mutableStateOf(DiscoverLibraryStats()) }
    var recentVaultNotes by remember {
        mutableStateOf<List<com.amresalehin.emregallery.pkm.UnifiedKnowledgeHit>>(emptyList())
    }
    var activeDiscoverNoteFile by remember { mutableStateOf<java.io.File?>(null) }

    val discoverVisibleMedia = remember(media, hidden, inBin, archive) {
        media.filter { item ->
            !item.isTrashed &&
                item.uri !in hidden &&
                item.uri !in inBin &&
                item.uri !in archive
        }
    }

    val rediscoverItems = remember(discoverVisibleMedia, discoverShuffleSeed) {
        computeRediscoverItems(discoverVisibleMedia, shuffleSeed = discoverShuffleSeed)
    }

    val knowledgeVersion by com.amresalehin.emregallery.pkm.KnowledgeLinkEvents.version.collectAsStateWithLifecycle()

    LaunchedEffect(isVisible, discoverVisibleMedia.size, restoreVersion) {
        if (!isVisible) return@LaunchedEffect
        discoverStats = withContext(Dispatchers.IO) {
            computeDiscoverLibraryStats(context.applicationContext, discoverVisibleMedia)
        }
    }

    LaunchedEffect(isVisible, knowledgeVersion) {
        if (!isVisible) return@LaunchedEffect
        recentVaultNotes = withContext(Dispatchers.IO) {
            runCatching {
                com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer.searchVaultAndIndexedDocs(
                    context = context.applicationContext,
                    query = "",
                    limit = 8
                )
            }.getOrDefault(emptyList())
        }
    }

    val openFilterInSearch: (com.amresalehin.emregallery.data.SearchFilterState, String) -> Unit = { filter, q ->
        onOpenSearchFilter?.invoke(filter, q)
    }

    val hapticFeedback = LocalHapticFeedback.current

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
            onRefresh?.invoke()
        },
        modifier = Modifier.fillMaxSize(),
        state = pullRefreshState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullRefreshState,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topContentPadding)
            )
        }
    ) {
        LazyColumn(
            flingBehavior = rememberGalleryFlingBehavior(),
            state = listState,
            modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topContentPadding,
            bottom = bottomContentPadding
        )
    ) {
        discoverLayoutConfig.visibleSections.forEach { section ->
            when (section) {
                DiscoverSectionId.SHORTCUTS -> {
        item(key = "collections_shortcuts", contentType = "collections_shortcuts") {
            // Top primary pills: Favourites & Bin
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CollectionPill(
                    title = "Favourites",
                    count = formatItemCount(favouritesCount),
                    icon = Icons.Default.Favorite,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onFilter("Favourites") },
                    modifier = Modifier.weight(1f)
                )
                CollectionPill(
                    title = "Bin",
                    count = formatItemCount(binCount),
                    icon = Icons.Outlined.Delete,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onFilter("Bin") },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(10.dp))

            // 2-column tiles: Locked folder & Inbox
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CollectionTile(
                    title = "Locked folder",
                    count = if (hiddenCount > 0) formatItemCount(hiddenCount) else "Private",
                    icon = Icons.Outlined.Lock,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onFilter("Hidden") },
                    modifier = Modifier.weight(1f)
                )
                CollectionTile(
                    title = "Inbox",
                    count = if (savedStackCount > 0) "$savedStackCount ${if (savedStackCount == 1) "item" else "items"}" else "Downloader",
                    icon = Icons.Default.Inbox,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onFilter("Inbox") },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(10.dp))

            // Browser and Archive are compact shortcuts, separate from the Downloader Inbox.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CollectionTile(
                    title = "Browser",
                    count = "Web browsing",
                    icon = Icons.Default.Language,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onOpenBrowser?.invoke() },
                    modifier = Modifier.weight(1f).testTag("albums_browser_tile")
                )
                CollectionTile(
                    title = "Archive",
                    count = formatItemCount(archiveCount),
                    icon = Icons.Outlined.Archive,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onFilter("Archive") },
                    modifier = Modifier.weight(1f).testTag("albums_archive_tile")
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CollectionTile(
                    title = "Tag Tree",
                    count = "Browse tags",
                    icon = Icons.Default.Tag,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onFilter("Tag Tree") },
                    modifier = Modifier.weight(1f).testTag("albums_tag_tree_tile")
                )
                CollectionTile(
                    title = "Constellation",
                    count = "Visual graph",
                    icon = Icons.Outlined.AutoAwesome,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onFilter("Constellation") },
                    modifier = Modifier.weight(1f).testTag("albums_constellation_tile")
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CollectionTile(
                    title = "Image Toolbox",
                    count = "12 image tools",
                    icon = Icons.Outlined.Tune,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onFilter("Image Toolbox") },
                    modifier = Modifier.weight(1f).testTag("albums_image_toolbox_tile")
                )
                CollectionTile(
                    title = "Video Editor",
                    count = "Timeline & effects",
                    icon = Icons.Default.VideoLibrary,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHigh,
                    onClick = { onFilter("Video Editor") },
                    modifier = Modifier.weight(1f).testTag("albums_video_editor_tile")
                )
            }
        }

                }
                DiscoverSectionId.MEMORIES_SERENDIPITY -> {
                    if (rediscoverItems.isNotEmpty()) {
                        item(key = "discover_rediscover", contentType = "discover_rediscover") {
                            DiscoverRediscoverSection(
                                items = rediscoverItems,
                                onShuffle = { discoverShuffleSeed++ },
                                onOpenMedia = { tapped, list ->
                                    if (onOpenMediaList != null) {
                                        onOpenMediaList(tapped, list)
                                    } else {
                                        onOpen(tapped)
                                    }
                                }
                            )
                        }
                    }
                }
                DiscoverSectionId.MEDIA_TYPES -> {
                    item(key = "discover_media_types", contentType = "discover_media_types") {
                        DiscoverMediaTypesSection(
                            stats = discoverStats,
                            onOpenSearchFilter = openFilterInSearch
                        )
                    }
                }
                DiscoverSectionId.PEOPLE -> {
        item(key = "collections_people", contentType = "collections_people") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("albums_people_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Header Row: face icon, "People", count, and "See all >" pill
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Face,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = "People",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = detectedPeople.size.toString(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // "See all >" Pill
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .clickable { onFilter("People") }
                                .testTag("album_face_see_all_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "See all",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = "See all people",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Single horizontal row containing very large circular faces
                    if (detectedPeople.isEmpty()) {
                        LazyRow(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            items(4) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                    modifier = Modifier
                                        .size(96.dp)
                                        .clickable { onFilter("People") }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Outlined.Face,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                                            modifier = Modifier.size(38.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        androidx.compose.foundation.lazy.LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            items(detectedPeople.size, key = { detectedPeople[it].id }) { index ->
                                val person = detectedPeople[index]
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(96.dp)
                                        .clickable {
                                            if (onOpenPerson != null) {
                                                onOpenPerson(person.id)
                                            } else {
                                                onFilter("People")
                                            }
                                        }
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                        modifier = Modifier.size(96.dp)
                                    ) {
                                        FaceCropThumbnail(
                                            mediaUri = person.portraitUri ?: person.sampleUri,
                                            faceIndex = person.portraitFaceIndex,
                                            engineId = person.engineId.ifBlank { selectedEngineId },
                                            contentDescription = person.displayName.takeIf { it.isNotBlank() } ?: "Person",
                                            bounds = person.portraitBounds,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(CircleShape)
                                        )
                                    }

                                    // Under each face: show name ONLY if configured/available. If not, show nothing!
                                    if (person.isNamed && person.displayName.isNotBlank()) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(
                                            text = person.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxWidth()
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
                DiscoverSectionId.VAULT_NOTES -> {
                    item(key = "discover_vault_notes", contentType = "discover_vault_notes") {
                        DiscoverVaultNotesSection(
                            recentNotes = recentVaultNotes,
                            onOpenNoteHit = { hit ->
                                val localPath = com.amresalehin.emregallery.pkm.KnowledgeUri.extractLocalPath(hit.uri)
                                val file = localPath?.let { java.io.File(it) }
                                if (file != null && file.exists() && file.isFile) {
                                    activeDiscoverNoteFile = file
                                } else {
                                    onOpenAskEmre?.invoke()
                                }
                            },
                            onCreateDailyNote = {
                                pinScope.launch {
                                    val dailyFile = withContext(Dispatchers.IO) {
                                        runCatching {
                                            com.amresalehin.emregallery.pkm.KnowledgeVaultManager.appendToDailyNote(
                                                context = context.applicationContext,
                                                entryText = ""
                                            )
                                        }.getOrNull()
                                    }
                                    if (dailyFile != null) {
                                        activeDiscoverNoteFile = dailyFile
                                        com.amresalehin.emregallery.pkm.KnowledgeLinkEvents.notifyChanged()
                                    } else {
                                        android.widget.Toast.makeText(
                                            context,
                                            "Could not open Daily Note",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            onOpenAskEmre = { onOpenAskEmre?.invoke() }
                        )
                    }
                }
                DiscoverSectionId.COLORS -> {
                    item(key = "discover_colors", contentType = "discover_colors") {
                        DiscoverColorsSection(
                            onSelectColor = { colorFilter ->
                                openFilterInSearch(
                                    com.amresalehin.emregallery.data.SearchFilterState(
                                        selectedColor = colorFilter.key
                                    ),
                                    ""
                                )
                            }
                        )
                    }
                }
                DiscoverSectionId.ALBUMS -> {
        item(key = "collections_albums", contentType = "collections_albums") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("albums_section_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Header Row: album icon, "Albums", count, and "See all >" pill
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoLibrary,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = "Albums",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = customAlbums.size.toString(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .clickable { onCreateAlbumClick("") }
                                    .testTag("albums_create_button")
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Add,
                                        contentDescription = "New album",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            // "See all >" Pill
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .clickable { onFilter("Albums") }
                                    .testTag("albums_see_all_button")
                            ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "See all",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = "See all albums",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        }
                    }

                    // Content Carousel or Empty State
                    if (customAlbums.isEmpty()) {
                        AlbumsEmptyState(onCreateClick = { onCreateAlbumClick("") })
                    } else {
                        LazyRow(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            itemsIndexed(orderedCustomAlbums, key = { _, album -> album.id }) { albumIndex, album ->
                                val palette = AlbumPalettes[albumIndex % AlbumPalettes.size]
                                val isPinned = album.id in pinnedAlbums
                                AlbumCardItem(
                                    album = album,
                                    palette = palette,
                                    previewItems = albumMediaData.albumPreviews[album.id].orEmpty(),
                                    itemCount = albumMediaData.albumCounts[album.id] ?: 0,
                                    isPinned = isPinned,
                                    onTogglePin = { pinScope.launch { prefsRepo.togglePinnedAlbum(album.id) } },
                                    onClick = { onOpenAlbum?.invoke(album) ?: onFilter(album.id) },
                                    onRename = {
                                        albumToRename = album
                                        renameText = album.name
                                    },
                                    onDelete = { albumToDelete = album }
                                )
                            }
                        }
                    }
                }
            }
        }

                }
                DiscoverSectionId.FOLDERS -> {
        item(key = "collections_folders", contentType = "collections_folders") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("folders_section_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Header Row: folder icon, "Folders", count, and "See all >" pill
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Folder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = "Folders",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = folders.size.toString(),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // "See all >" Pill
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .clickable { onFilter("Folders") }
                                .testTag("folders_see_all_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "See all",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(
                                    imageVector = Icons.Default.ChevronRight,
                                    contentDescription = "See all folders",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Content Carousel or Empty State
                    if (folders.isEmpty()) {
                        FoldersEmptyState()
                    } else {
                        LazyRow(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val orderedFolders = if (pinnedFolders.isEmpty()) folders else folders.sortedByDescending { it.key in pinnedFolders }
                            itemsIndexed(orderedFolders, key = { _, folder -> folder.key }) { folderIndex, folder ->
                                val palette = FolderPalettes[folderIndex % FolderPalettes.size]
                                val isPinned = folder.key in pinnedFolders
                                FolderCardItem(
                                    folderKey = folder.key,
                                    items = folder.previewItems,
                                    itemCount = folder.count,
                                    palette = palette,
                                    isPinned = isPinned,
                                    onTogglePin = { pinScope.launch { prefsRepo.togglePinnedFolder(folder.key) } },
                                    onClick = { onOpenFolder(folder.key) }
                                )
                            }
                        }
                    }
                }
            }
        }

                }
                DiscoverSectionId.LIBRARY_HEALTH -> {
                    item(key = "discover_library_health", contentType = "discover_library_health") {
                        DiscoverLibraryHealthSection(
                            stats = discoverStats,
                            onOpenUnanalyzed = {
                                openFilterInSearch(
                                    com.amresalehin.emregallery.data.SearchFilterState(
                                        aiFilter = com.amresalehin.emregallery.data.AiFilter.NOT_ANALYZED
                                    ),
                                    ""
                                )
                            },
                            onOpenNoLocation = {
                                openFilterInSearch(
                                    com.amresalehin.emregallery.data.SearchFilterState(
                                        gpsFilter = com.amresalehin.emregallery.data.GpsFilter.NO_GPS
                                    ),
                                    ""
                                )
                            },
                            onOpenIndexingStatus = { onOpenIndexingStatus?.invoke() },
                            onOpenFiles = { onOpenFiles?.invoke() }
                        )
                    }
                }
                DiscoverSectionId.MAP -> {
        item(key = "collections_map", contentType = "collections_map") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 2.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onFilter("Map") }
                    .testTag("albums_map_card")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(20.dp))
                ) {
                    // Packaged vector artwork: detailed street/park/river illustration with no
                    // MapView, network tile requests, or runtime map rendering.
                    ComposeImage(
                        painter = painterResource(id = com.amresalehin.emregallery.R.drawable.map_preview),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.78f)
                                    )
                                )
                            )
                    )

                    // Content overlay
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                modifier = Modifier.size(50.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Outlined.Place,
                                        contentDescription = "Map and Places",
                                        modifier = Modifier.size(28.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        Text(
                            text = "Map",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

                }
            }
        }

        item(key = "discover_customize_footer", contentType = "discover_customize_footer") {
            CustomizeDiscoverFooterButton(
                onClick = { showCustomizeDiscoverDialog = true }
            )
        }
    }
    }

    if (showCustomizeDiscoverDialog) {
        CustomizeDiscoverDialog(
            config = discoverLayoutConfig,
            onUpdate = { updated ->
                discoverLayoutConfig = updated
                DiscoverLayoutPrefs.save(context, updated)
            },
            onReset = {
                discoverLayoutConfig = DiscoverLayoutPrefs.reset(context)
            },
            onDismiss = { showCustomizeDiscoverDialog = false }
        )
    }

    activeDiscoverNoteFile?.let { noteFile ->
        InAppMarkdownNoteDialog(
            file = noteFile,
            onDismiss = { activeDiscoverNoteFile = null },
            onSaved = {
                com.amresalehin.emregallery.pkm.KnowledgeLinkEvents.notifyChanged()
            }
        )
    }
}

data class CardPalette(
    val bgColor: Color,
    val textColor: Color,
    val badgeBg: Color
)

private val FolderPalettes = listOf(
    CardPalette(bgColor = Color(0xFFFFD572), textColor = Color(0xFF231B05), badgeBg = Color(0xFF383120)),
    CardPalette(bgColor = Color(0xFFA5D1FE), textColor = Color(0xFF0F1E2E), badgeBg = Color(0xFF22364A)),
    CardPalette(bgColor = Color(0xFFD6B4FC), textColor = Color(0xFF251336), badgeBg = Color(0xFF3B274B)),
    CardPalette(bgColor = Color(0xFFA6E5A8), textColor = Color(0xFF132B14), badgeBg = Color(0xFF243E26)),
    CardPalette(bgColor = Color(0xFFFFB5B5), textColor = Color(0xFF331414), badgeBg = Color(0xFF4A2626)),
    CardPalette(bgColor = Color(0xFF98E8DE), textColor = Color(0xFF0E2B27), badgeBg = Color(0xFF1E3F3C)),
    CardPalette(bgColor = Color(0xFFFFC39A), textColor = Color(0xFF331B0A), badgeBg = Color(0xFF4D301C))
)

private val AlbumPalettes = listOf(
    CardPalette(bgColor = Color(0xFFE8DEF8), textColor = Color(0xFF25163D), badgeBg = Color(0xFF3C2754)),
    CardPalette(bgColor = Color(0xFFFFD8E4), textColor = Color(0xFF3B1020), badgeBg = Color(0xFF522234)),
    CardPalette(bgColor = Color(0xFFD0E4FF), textColor = Color(0xFF0A223B), badgeBg = Color(0xFF1E3A57)),
    CardPalette(bgColor = Color(0xFFBCEBD9), textColor = Color(0xFF0D2D23), badgeBg = Color(0xFF234539)),
    CardPalette(bgColor = Color(0xFFFFF0B3), textColor = Color(0xFF332505), badgeBg = Color(0xFF4A3815)),
    CardPalette(bgColor = Color(0xFFFFD9D0), textColor = Color(0xFF3B120B), badgeBg = Color(0xFF54251D))
)

private val DefaultFolderTabShape = FolderTabShape()

class FolderTabShape(
    private val tabWidthRatio: Float = 0.44f,
    private val tabHeightDp: Dp = 12.dp,
    private val cornerRadiusDp: Dp = 18.dp
) : Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): androidx.compose.ui.graphics.Outline {
        val r = with(density) { cornerRadiusDp.toPx() }
        val th = with(density) { tabHeightDp.toPx() }
        val tw = (size.width * tabWidthRatio).coerceAtMost(size.width - r * 2)
        val w = size.width
        val h = size.height

        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, r)
            quadraticTo(0f, 0f, r, 0f)
            lineTo(tw - r * 0.5f, 0f)
            cubicTo(
                tw, 0f,
                tw + 3f, th,
                tw + r * 0.7f, th
            )
            lineTo(w - r, th)
            quadraticTo(w, th, w, th + r)
            lineTo(w, h - r)
            quadraticTo(w, h, w - r, h)
            lineTo(r, h)
            quadraticTo(0f, h, 0f, h - r)
            close()
        }
        return androidx.compose.ui.graphics.Outline.Generic(path)
    }
}

@Composable
private fun FolderCardItem(
    folderKey: String,
    items: List<MediaItem>,
    itemCount: Int,
    palette: CardPalette,
    isPinned: Boolean = false,
    onTogglePin: () -> Unit = {},
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val folderTitle = folderKey.substringAfterLast('/').ifBlank { "Internal storage" }
    var menuOpen by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .width(160.dp)
            .height(220.dp)
            .testTag("folder_card_${folderTitle.replace(' ', '_')}")
    ) {
        Surface(
            shape = DefaultFolderTabShape,
            color = palette.bgColor,
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onClick)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 10.dp, top = 26.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // 2x2 Collage of up to 4 images
                Collage2x2(
                    items = items.take(4),
                    palette = palette,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(136.dp)
                )

                // Bottom title row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isPinned) {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = "Pinned",
                                tint = palette.textColor,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = folderTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { menuOpen = true },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "Folder options",
                                tint = palette.textColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (menuOpen) {
                        DropdownMenu(
                            expanded = true,
                            onDismissRequest = { menuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(if (isPinned) "Unpin" else "Pin") },
                                onClick = {
                                    menuOpen = false
                                    onTogglePin()
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.PushPin, contentDescription = null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Open folder") },
                                onClick = {
                                    menuOpen = false
                                    onClick()
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                                }
                            )
                        }
                        }
                    }
                }
            }
        }

        // Count badge positioned in the top-right recess outside the folder-tab clip
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = palette.badgeBg.copy(alpha = 0.92f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 2.dp, end = 8.dp)
        ) {
            Text(
                text = itemCount.toString(),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                ),
                color = Color.White,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun AlbumCardItem(
    album: CustomAlbum,
    palette: CardPalette,
    previewItems: List<MediaItem>,
    itemCount: Int,
    isPinned: Boolean = false,
    onTogglePin: () -> Unit = {},
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = palette.bgColor,
        border = BorderStroke(1.5.dp, palette.textColor.copy(alpha = 0.22f)),
        modifier = modifier
            .width(160.dp)
            .height(220.dp)
            .clickable(onClick = onClick)
            .testTag("album_card_${album.id}")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Album spine binding accent on left
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .padding(vertical = 14.dp)
                    .align(Alignment.CenterStart)
                    .background(
                        palette.textColor.copy(alpha = 0.16f),
                        RoundedCornerShape(2.dp)
                    )
            )

            // Count badge at top-right
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.badgeBg.copy(alpha = 0.92f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 8.dp)
            ) {
                Text(
                    text = itemCount.toString(),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    ),
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 12.dp, end = 10.dp, top = 26.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // 2x2 collage
                Collage2x2(
                    items = previewItems,
                    palette = palette,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(136.dp)
                )

                // Bottom title row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (isPinned) {
                                Icon(
                                    imageVector = Icons.Default.PushPin,
                                    contentDescription = "Pinned",
                                    tint = palette.textColor,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                            Text(
                                text = album.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = palette.textColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (album.parentPath.isNotBlank()) {
                            Text(
                                text = album.parentPath,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textColor.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { menuOpen = true },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "Album options",
                                tint = palette.textColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (menuOpen) {
                        DropdownMenu(
                            expanded = true,
                            onDismissRequest = { menuOpen = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(if (isPinned) "Unpin" else "Pin") },
                                onClick = {
                                    menuOpen = false
                                    onTogglePin()
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.PushPin, contentDescription = null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Open album") },
                                onClick = {
                                    menuOpen = false
                                    onClick()
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.PhotoLibrary, contentDescription = null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Rename") },
                                onClick = {
                                    menuOpen = false
                                    onRename()
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Edit, contentDescription = null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                onClick = {
                                    menuOpen = false
                                    onDelete()
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Delete, contentDescription = null)
                                }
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
private fun Collage2x2(
    items: List<MediaItem>,
    palette: CardPalette,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CollageCell(
                item = items.getOrNull(0),
                palette = palette,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            CollageCell(
                item = items.getOrNull(1),
                palette = palette,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CollageCell(
                item = items.getOrNull(2),
                palette = palette,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            CollageCell(
                item = items.getOrNull(3),
                palette = palette,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }
    }
}

@Composable
private fun CollageCell(
    item: MediaItem?,
    palette: CardPalette,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(palette.textColor.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center
    ) {
        if (item != null) {
            val context = LocalContext.current
            AsyncImage(
                model = remember(item.uri, context) {
                    ThumbnailUtils.buildThumbnailRequest(context, item.uri, 200, 200)
                },
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(
                imageVector = Icons.Default.Image,
                contentDescription = null,
                tint = palette.textColor.copy(alpha = 0.22f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun AlbumsEmptyState(
    onCreateClick: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val cardBg = if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface
    val cardBorder = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.4f else 0.55f)
    val textBarPrimary = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDark) 0.32f else 0.22f)
    val textBarSecondary = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDark) 0.20f else 0.12f)

    LazyRow(
        flingBehavior = rememberGalleryFlingBehavior(),
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(4) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cardBg,
                border = BorderStroke(1.dp, cardBorder),
                modifier = Modifier
                    .width(160.dp)
                    .height(220.dp)
                    .clickable { onCreateClick() }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    // 2x2 placeholder grid
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(136.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PlaceholderGridCell(Modifier.weight(1f).fillMaxHeight())
                            PlaceholderGridCell(Modifier.weight(1f).fillMaxHeight())
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PlaceholderGridCell(Modifier.weight(1f).fillMaxHeight())
                            PlaceholderGridCell(Modifier.weight(1f).fillMaxHeight())
                        }
                    }

                    // Skeleton text bars at bottom
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.68f)
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(textBarPrimary)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.42f)
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(textBarSecondary)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FoldersEmptyState() {
    val isDark = isSystemInDarkTheme()
    val cardBg = if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface
    val cardBorder = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.4f else 0.55f)
    val textBarPrimary = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDark) 0.32f else 0.22f)
    val textBarSecondary = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDark) 0.20f else 0.12f)

    LazyRow(
        flingBehavior = rememberGalleryFlingBehavior(),
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(4) {
            Surface(
                shape = DefaultFolderTabShape,
                color = cardBg,
                border = BorderStroke(1.dp, cardBorder),
                modifier = Modifier
                    .width(160.dp)
                    .height(220.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 10.dp, end = 10.dp, top = 26.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(136.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PlaceholderGridCell(Modifier.weight(1f).fillMaxHeight())
                            PlaceholderGridCell(Modifier.weight(1f).fillMaxHeight())
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PlaceholderGridCell(Modifier.weight(1f).fillMaxHeight())
                            PlaceholderGridCell(Modifier.weight(1f).fillMaxHeight())
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.68f)
                                .height(10.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(textBarPrimary)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.42f)
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(textBarSecondary)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceholderGridCell(modifier: Modifier = Modifier) {
    val isDark = isSystemInDarkTheme()
    val cellBg = if (isDark) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer
    val iconTint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (isDark) 0.38f else 0.32f)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(cellBg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.Image,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp)
        )
    }
}
