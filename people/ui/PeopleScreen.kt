package com.amresalehin.emregallery.people.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.ui.EmreMicIcon
import com.amresalehin.emregallery.core.ui.rememberVoiceInputController
import com.amresalehin.emregallery.core.ui.shouldInterceptPeopleBack
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceStoreEvents
import com.amresalehin.emregallery.people.data.PersonSummary
import com.amresalehin.emregallery.people.data.StoredFace
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.studio.backup.BackupRestoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class PeopleTab(val label: String) {
    HOME("People"),
    HIDDEN("Hidden")
}

/**
 * Streamlined, minimalist monochrome People screen supporting both
 * YOLO v5 and Buffalo L on-device face recognition pipelines.
 */
@Composable
fun PeopleScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenIndexStatus: () -> Unit,
    initialPersonId: String? = null,
    isVisible: Boolean = true,
    gridColumns: Int = 3,
    @Suppress("UNUSED_PARAMETER") gridStyle: String = "square",
    onOpenPersonMedia: ((MediaItem, List<MediaItem>) -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") isMediaCatalogReady: Boolean = true,
    @Suppress("UNUSED_PARAMETER") isRefreshing: Boolean = false,
    @Suppress("UNUSED_PARAMETER") onRefresh: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val restoreVersion by BackupRestoreEvents.restoreVersion.collectAsStateWithLifecycle()
    val storeVersion by FaceStoreEvents.versionFlow.collectAsStateWithLifecycle()
    val activeEngineId by remember(context) { FaceRecognitionSettings.activeEngineFlow(context) }.collectAsStateWithLifecycle()
    val store = remember(context, restoreVersion) { FaceClusterStore.getInstance(context.applicationContext) }
    val photoByUri = remember(media) { media.associateBy { it.uri } }

    var activeTab by remember { mutableStateOf(PeopleTab.HOME) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedPersonId by remember(initialPersonId) { mutableStateOf(initialPersonId) }
    var visiblePeople by remember(restoreVersion, activeEngineId) { mutableStateOf(store.getCachedVisiblePeople(activeEngineId).orEmpty()) }
    var hiddenPeople by remember(restoreVersion) { mutableStateOf<List<PersonSummary>>(emptyList()) }
    var personFaces by remember { mutableStateOf<List<StoredFace>>(emptyList()) }

    var renamingPerson by remember { mutableStateOf<PersonSummary?>(null) }
    var mergingPerson by remember { mutableStateOf<PersonSummary?>(null) }
    var editingFace by remember { mutableStateOf<StoredFace?>(null) }

    val voiceController = rememberVoiceInputController(
        onPartialResult = { searchQuery = it },
        onFinalResult = { searchQuery = it },
        onError = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
    )

    LaunchedEffect(storeVersion, restoreVersion, isVisible, activeEngineId) {
        if (!isVisible) return@LaunchedEffect
        val (vis, hid) = withContext(Dispatchers.IO) {
            store.loadVisiblePeopleCached(activeEngineId) to store.loadHiddenPeople(activeEngineId)
        }
        visiblePeople = vis
        hiddenPeople = hid
    }

    LaunchedEffect(selectedPersonId, storeVersion, restoreVersion) {
        val pid = selectedPersonId
        personFaces = if (pid == null) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) { store.facesForPerson(pid) }
        }
    }

    val allPeople = remember(visiblePeople, hiddenPeople) { visiblePeople + hiddenPeople }
    val selectedPerson = remember(selectedPersonId, allPeople) {
        allPeople.firstOrNull { it.id == selectedPersonId }
    }

    val interceptBack = shouldInterceptPeopleBack(
        isVisible = isVisible,
        isBulkManagingPersonFaces = false,
        selectedPersonId = selectedPersonId,
        initialPersonId = initialPersonId,
        isDetailSearchFocused = false,
        hasActiveDetailFilters = false,
        activeTab = activeTab,
        isMainSearchFocused = false,
        searchQuery = searchQuery,
        isMainPhotoSearchActive = false
    ) || renamingPerson != null || mergingPerson != null || editingFace != null
    BackHandler(enabled = interceptBack) {
        when {
            renamingPerson != null -> renamingPerson = null
            mergingPerson != null -> mergingPerson = null
            editingFace != null -> editingFace = null
            selectedPersonId != null && selectedPersonId != initialPersonId -> selectedPersonId = null
            searchQuery.isNotBlank() -> searchQuery = ""
            activeTab != PeopleTab.HOME -> activeTab = PeopleTab.HOME
            else -> onBack()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (selectedPerson != null) {
                PersonDetailView(
                    person = selectedPerson,
                    faces = personFaces,
                    photoByUri = photoByUri,
                    gridColumns = gridColumns.coerceIn(2, 5),
                    onBack = {
                        if (initialPersonId != null && selectedPersonId == initialPersonId) onBack()
                        else selectedPersonId = null
                    },
                    onOpenPhoto = { item, ordered ->
                        if (onOpenPersonMedia != null) onOpenPersonMedia(item, ordered) else onOpenMedia(item)
                    },
                    onRename = { renamingPerson = selectedPerson },
                    onMerge = { mergingPerson = selectedPerson },
                    onToggleHidden = {
                        scope.launch(Dispatchers.IO) {
                            store.setPersonHidden(selectedPerson.id, !selectedPerson.isHidden)
                        }
                    },
                    onSetCover = { face ->
                        scope.launch(Dispatchers.IO) {
                            store.setPersonCoverFace(selectedPerson.id, face.mediaUri, face.faceIndex)
                        }
                    },
                    onRemoveFace = { face ->
                        scope.launch(Dispatchers.IO) {
                            store.removeFaceFromPerson(face.mediaUri, face.faceIndex, activeEngineId)
                        }
                    }
                )
            } else {
                PeopleGridView(
                    activeTab = activeTab,
                    onSelectTab = { activeTab = it },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    isVoiceListening = voiceController.isListening,
                    onToggleVoice = { voiceController.toggleListening() },
                    people = if (activeTab == PeopleTab.HOME) visiblePeople else hiddenPeople,
                    hiddenCount = hiddenPeople.size,
                    onBack = onBack,
                    onOpenIndexStatus = onOpenIndexStatus,
                    onOpenPerson = { selectedPersonId = it.id }
                )
            }
        }
    }

    renamingPerson?.let { target ->
        RenamePersonDialog(
            initialName = target.displayName,
            onDismiss = { renamingPerson = null },
            onConfirm = { newName ->
                renamingPerson = null
                scope.launch(Dispatchers.IO) { store.renamePerson(target.id, newName) }
            }
        )
    }

    mergingPerson?.let { source ->
        AssignFacesSheet(
            faceCount = source.faceCount,
            allPeople = allPeople,
            excludePersonId = source.id,
            onDismiss = { mergingPerson = null },
            onAssignToExisting = { target ->
                mergingPerson = null
                scope.launch(Dispatchers.IO) {
                    store.mergePeople(source.id, target.id)
                    withContext(Dispatchers.Main) { selectedPersonId = target.id }
                }
            },
            onCreateNewPerson = { name ->
                mergingPerson = null
                scope.launch(Dispatchers.IO) { store.renamePerson(source.id, name) }
            }
        )
    }
}

@Composable
private fun PeopleGridView(
    activeTab: PeopleTab,
    onSelectTab: (PeopleTab) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    isVoiceListening: Boolean,
    onToggleVoice: () -> Unit,
    people: List<PersonSummary>,
    hiddenCount: Int,
    onBack: () -> Unit,
    onOpenIndexStatus: () -> Unit,
    onOpenPerson: (PersonSummary) -> Unit
) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val showBackToTop by remember { derivedStateOf { gridState.firstVisibleItemIndex > 4 } }

    val filtered = remember(people, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) people
        else people.filter { it.displayName.contains(q, ignoreCase = true) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Minimal header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        text = "People",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                IconButton(onClick = onOpenIndexStatus) {
                    Icon(Icons.Outlined.Tune, contentDescription = "Face indexing")
                }
            }

            // Search + Voice
            PeopleSheetSearchField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = "Search people",
                trailingContent = {
                    IconButton(onClick = onToggleVoice, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = EmreMicIcon,
                            contentDescription = "Voice search",
                            tint = if (isVoiceListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            // Monochrome filter pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PeopleMinimalPill(
                    label = "People",
                    selected = activeTab == PeopleTab.HOME,
                    onClick = { onSelectTab(PeopleTab.HOME) }
                )
                if (hiddenCount > 0 || activeTab == PeopleTab.HIDDEN) {
                    PeopleMinimalPill(
                        label = if (hiddenCount > 0) "Hidden ($hiddenCount)" else "Hidden",
                        selected = activeTab == PeopleTab.HIDDEN,
                        onClick = { onSelectTab(PeopleTab.HIDDEN) }
                    )
                }
            }

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Face,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = if (searchQuery.isNotBlank()) "No matching people" else "No people yet",
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (searchQuery.isBlank() && activeTab == PeopleTab.HOME) {
                            PeopleMinimalPill(
                                label = "Face indexing",
                                selected = true,
                                onClick = onOpenIndexStatus
                            )
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(filtered, key = { it.id }) { person ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenPerson(person) }
                        ) {
                            PeopleFaceThumbnail(
                                mediaUri = person.portraitUri,
                                faceIndex = person.portraitFaceIndex,
                                engineId = person.engineId,
                                bounds = person.portraitBounds,
                                fallbackText = person.displayName,
                                contentDescription = person.displayName.ifBlank { "Person" },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(CircleShape)
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = person.displayName.ifBlank { "Add name" },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (person.isNamed) FontWeight.Medium else FontWeight.Normal,
                                color = if (person.isNamed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "${person.faceCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        if (showBackToTop) {
            SmallFloatingActionButton(
                onClick = { scope.launch { gridState.scrollToItem(0) } },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 2.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Back to top")
            }
        }
    }
}

@Composable
private fun PersonDetailView(
    person: PersonSummary,
    faces: List<StoredFace>,
    photoByUri: Map<String, MediaItem>,
    gridColumns: Int,
    onBack: () -> Unit,
    onOpenPhoto: (MediaItem, List<MediaItem>) -> Unit,
    onRename: () -> Unit,
    onMerge: () -> Unit,
    onToggleHidden: () -> Unit,
    onSetCover: (StoredFace) -> Unit,
    onRemoveFace: (StoredFace) -> Unit
) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val showBackToTop by remember { derivedStateOf { gridState.firstVisibleItemIndex > 6 } }
    var menuExpanded by remember { mutableStateOf(false) }
    var actionFace by remember { mutableStateOf<StoredFace?>(null) }

    val orderedItems = remember(faces, photoByUri) {
        faces.mapNotNull { face -> photoByUri[face.mediaUri]?.let { face to it } }
            .distinctBy { it.second.uri }
    }
    val orderedMedia = remember(orderedItems) { orderedItems.map { it.second } }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
                PeopleFaceThumbnail(
                    mediaUri = person.portraitUri,
                    faceIndex = person.portraitFaceIndex,
                    engineId = person.engineId,
                    bounds = person.portraitBounds,
                    fallbackText = person.displayName,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                        .clickable(onClick = onRename)
                ) {
                    Text(
                        text = person.displayName.ifBlank { "Add name" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${orderedMedia.size} photos",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                            onClick = { menuExpanded = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("Merge") },
                            leadingIcon = { Icon(Icons.Outlined.CompareArrows, null) },
                            onClick = { menuExpanded = false; onMerge() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (person.isHidden) "Unhide" else "Hide") },
                            leadingIcon = {
                                Icon(
                                    if (person.isHidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                    null
                                )
                            },
                            onClick = { menuExpanded = false; onToggleHidden() }
                        )
                    }
                }
            }

            if (orderedItems.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No photos",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(gridColumns),
                    contentPadding = PaddingValues(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(orderedItems, key = { it.second.uri }) { (face, item) ->
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { onOpenPhoto(item, orderedMedia) }
                        ) {
                            AsyncImage(
                                model = item.uri,
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            IconButton(
                                onClick = { actionFace = face },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = "Photo options",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showBackToTop) {
            SmallFloatingActionButton(
                onClick = { scope.launch { gridState.scrollToItem(0) } },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Back to top")
            }
        }
    }

    actionFace?.let { face ->
        AlertDialog(
            onDismissRequest = { actionFace = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Photo options", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PeopleMinimalPill(
                        label = "Set as cover",
                        onClick = {
                            actionFace = null
                            onSetCover(face)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    PeopleMinimalPill(
                        label = "Not this person",
                        onClick = {
                            actionFace = null
                            onRemoveFace(face)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { actionFace = null }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun RenamePersonDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Name person", style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                shape = RoundedCornerShape(22.dp),
                placeholder = { Text("Name") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
