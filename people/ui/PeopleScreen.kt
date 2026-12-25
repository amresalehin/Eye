package com.amresalehin.emregallery.people.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emregallery.gallery.home.FastScrollSection
import com.amresalehin.emregallery.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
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
import androidx.compose.foundation.lazy.LazyColumn
import com.amresalehin.emregallery.people.data.CoAppearanceSummary
import com.amresalehin.emregallery.people.data.CorrectionEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import com.amresalehin.emregallery.people.data.FaceStoreEvents
import com.amresalehin.emregallery.people.data.MergeSuggestion
import com.amresalehin.emregallery.people.data.PersonFact
import com.amresalehin.emregallery.people.data.PersonRelation
import com.amresalehin.emregallery.people.data.PersonRelationType
import com.amresalehin.emregallery.people.data.PersonSummary
import com.amresalehin.emregallery.people.data.StoredFace
import com.amresalehin.emregallery.studio.backup.BackupRestoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PersonDetailTab(val label: String) {
    PHOTOS("Photos"),
    FACES("Faces")
}

private enum class PersonPhotoFilter(val label: String) {
    ALL("All"),
    SOLO("Solo"),
    GROUP("Group")
}

/**
 * Streamlined, minimalist monochrome People screen supporting both
 * YOLO v5 and Buffalo L on-device face recognition pipelines, with:
 * - Auto-merge duplicate suggestions
 * - Undoable person edits (rename, merge, split/remove face)
 * - "Me" self-identity anchor, person-relationship graph, fact memory,
 *   co-appearance ("Appears with") filters, and Solo / Group photo views.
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
    var visiblePeople by remember(restoreVersion, activeEngineId) {
        mutableStateOf(store.getCachedVisiblePeople(activeEngineId).orEmpty())
    }
    var hiddenPeople by remember(restoreVersion) { mutableStateOf<List<PersonSummary>>(emptyList()) }
    var mergeSuggestions by remember(restoreVersion, activeEngineId) { mutableStateOf<List<MergeSuggestion>>(emptyList()) }
    var recentCorrections by remember(restoreVersion, activeEngineId) { mutableStateOf<List<CorrectionEntry>>(emptyList()) }
    val hasUndoHistory = recentCorrections.isNotEmpty()
    var queryMatchedPersonIds by remember { mutableStateOf<Set<String>?>(null) }

    var personFaces by remember { mutableStateOf<List<StoredFace>>(emptyList()) }
    var personMediaUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var personRelations by remember { mutableStateOf<List<PersonRelation>>(emptyList()) }
    var personFacts by remember { mutableStateOf<List<PersonFact>>(emptyList()) }
    var personCoAppearances by remember { mutableStateOf<List<CoAppearanceSummary>>(emptyList()) }
    var soloMediaUris by remember { mutableStateOf<Set<String>>(emptySet()) }
    var groupMediaUris by remember { mutableStateOf<Set<String>>(emptySet()) }

    var renamingPerson by remember { mutableStateOf<PersonSummary?>(null) }
    var mergingPerson by remember { mutableStateOf<PersonSummary?>(null) }
    var editingFace by remember { mutableStateOf<StoredFace?>(null) }
    var showMergeSuggestionsDialog by remember { mutableStateOf(false) }
    var editingRelationsFor by remember { mutableStateOf<PersonSummary?>(null) }
    var editingFactsFor by remember { mutableStateOf<PersonSummary?>(null) }

    val voiceController = rememberVoiceInputController(
        onPartialResult = { searchQuery = it },
        onFinalResult = { searchQuery = it },
        onError = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
    )

    fun showUndoableSnackbar(message: String) {
        scope.launch {
            val res = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = "Undo",
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed) {
                val undone = withContext(Dispatchers.IO) { store.undoLastCorrection(activeEngineId) }
                if (undone != null) {
                    snackbarHostState.showSnackbar(undone, duration = SnackbarDuration.Short)
                }
            }
        }
    }

    LaunchedEffect(storeVersion, restoreVersion, isVisible, activeEngineId) {
        if (!isVisible) return@LaunchedEffect
        // Stage 1: render visible people immediately (from cache or single-pass batch load)
        val vis = withContext(Dispatchers.IO) {
            runCatching { store.loadVisiblePeopleCached(activeEngineId) }.getOrDefault(emptyList())
        }
        visiblePeople = vis
        // Stage 2: load secondary tabs & merge suggestions without blocking first frame
        val secondary = withContext(Dispatchers.IO) {
            val hid = runCatching { store.loadHiddenPeople(activeEngineId) }.getOrDefault(emptyList())
            val suggestions = runCatching { store.findMergeSuggestions(activeEngineId, limit = 10) }.getOrDefault(emptyList())
            val history = runCatching { store.getRecentCorrections(activeEngineId, limit = 25) }.getOrDefault(emptyList())
            Triple(hid, suggestions, history)
        }
        hiddenPeople = secondary.first
        mergeSuggestions = secondary.second
        recentCorrections = secondary.third
    }

    LaunchedEffect(searchQuery, storeVersion, activeEngineId) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            queryMatchedPersonIds = null
        } else {
            delay(120L)
            queryMatchedPersonIds = withContext(Dispatchers.IO) {
                val byRel = store.findPeopleByRelationQuery(q, activeEngineId).map { it.id }
                val byFact = store.findPeopleByFactOrAlias(q, activeEngineId).map { it.id }
                (byRel + byFact).toSet()
            }
        }
    }

    LaunchedEffect(selectedPersonId, storeVersion, restoreVersion) {
        val pid = selectedPersonId
        if (pid == null) {
            personFaces = emptyList()
            personMediaUris = emptySet()
            personRelations = emptyList()
            personFacts = emptyList()
            personCoAppearances = emptyList()
            soloMediaUris = emptySet()
            groupMediaUris = emptySet()
        } else {
            // Stage 1: primary grid items & badges first
            val primary = withContext(Dispatchers.IO) {
                val faces = runCatching { store.facesForPerson(pid) }.getOrDefault(emptyList())
                val uris = if (faces.isNotEmpty()) faces.mapTo(LinkedHashSet()) { it.mediaUri }
                    else runCatching { store.mediaUrisForPerson(pid) }.getOrDefault(emptySet())
                val rels = runCatching { store.relationsForPerson(pid) }.getOrDefault(emptyList())
                val facts = runCatching { store.factsForPerson(pid) }.getOrDefault(emptyList())
                Pair(faces to uris, rels to facts)
            }
            personFaces = primary.first.first
            personMediaUris = primary.first.second
            personRelations = primary.second.first
            personFacts = primary.second.second
            // Stage 2: co-appearances + single-pass solo/group split
            val secondary = withContext(Dispatchers.IO) {
                val coApps = runCatching { store.coAppearancesForPerson(pid, limit = 12) }.getOrDefault(emptyList())
                val (solos, groups) = runCatching { store.splitSoloAndGroupMediaUris(pid) }.getOrDefault(emptySet<String>() to emptySet())
                Triple(coApps, solos, groups)
            }
            personCoAppearances = secondary.first
            soloMediaUris = secondary.second
            groupMediaUris = secondary.third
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
    ) || renamingPerson != null || mergingPerson != null || editingFace != null ||
        showMergeSuggestionsDialog || editingRelationsFor != null || editingFactsFor != null

    BackHandler(enabled = interceptBack) {
        when {
            renamingPerson != null -> renamingPerson = null
            mergingPerson != null -> mergingPerson = null
            editingFace != null -> editingFace = null
            showMergeSuggestionsDialog -> showMergeSuggestionsDialog = false
            editingRelationsFor != null -> editingRelationsFor = null
            editingFactsFor != null -> editingFactsFor = null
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
                    mediaUris = personMediaUris,
                    relations = personRelations,
                    facts = personFacts,
                    coAppearances = personCoAppearances,
                    soloMediaUris = soloMediaUris,
                    groupMediaUris = groupMediaUris,
                    hasUndoHistory = hasUndoHistory,
                    photoByUri = photoByUri,
                    gridColumns = gridColumns.coerceIn(2, 5),
                    loadSharedUris = { otherId, exactOnly ->
                        withContext(Dispatchers.IO) {
                            if (exactOnly) {
                                store.exactSharedMediaUris(listOf(selectedPerson.id, otherId), activeEngineId)
                            } else {
                                store.sharedMediaUris(selectedPerson.id, otherId)
                            }
                        }
                    },
                    onBack = {
                        if (initialPersonId != null && selectedPersonId == initialPersonId) onBack()
                        else selectedPersonId = null
                    },
                    onOpenPhoto = { item, ordered ->
                        if (onOpenPersonMedia != null) onOpenPersonMedia(item, ordered) else onOpenMedia(item)
                    },
                    onOpenPerson = { selectedPersonId = it },
                    onRename = { renamingPerson = selectedPerson },
                    onMerge = { mergingPerson = selectedPerson },
                    onToggleMe = {
                        scope.launch(Dispatchers.IO) {
                            store.setPersonAsMe(selectedPerson.id, !selectedPerson.isMe)
                        }
                    },
                    onTogglePet = {
                        scope.launch(Dispatchers.IO) {
                            store.setPersonIsPet(selectedPerson.id, !selectedPerson.isPet)
                        }
                    },
                    onManageRelations = { editingRelationsFor = selectedPerson },
                    onManageFacts = { editingFactsFor = selectedPerson },
                    onUndoLast = {
                        scope.launch {
                            val undone = withContext(Dispatchers.IO) { store.undoLastCorrection(activeEngineId) }
                            if (undone != null) snackbarHostState.showSnackbar(undone)
                        }
                    },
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
                        showUndoableSnackbar("Removed face from person")
                    }
                )
            } else {
                PeopleGridView(
                    activeTab = activeTab,
                    onSelectTab = { activeTab = it },
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    extraMatchedIds = queryMatchedPersonIds.orEmpty(),
                    isVoiceListening = voiceController.isListening,
                    onToggleVoice = { voiceController.toggleListening() },
                    people = if (activeTab == PeopleTab.HOME) visiblePeople else hiddenPeople,
                    hiddenCount = hiddenPeople.size,
                    mergeSuggestionCount = mergeSuggestions.size,
                    recentCorrections = recentCorrections,
                    onUndoLast = {
                        scope.launch {
                            val undone = withContext(Dispatchers.IO) { store.undoLastCorrection(activeEngineId) }
                            if (undone != null) snackbarHostState.showSnackbar(undone)
                        }
                    },
                    onOpenMergeSuggestions = { showMergeSuggestionsDialog = true },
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
                showUndoableSnackbar("Updated name")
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
                showUndoableSnackbar("Merged people")
            },
            onCreateNewPerson = { name ->
                mergingPerson = null
                scope.launch(Dispatchers.IO) { store.renamePerson(source.id, name) }
                showUndoableSnackbar("Updated name")
            }
        )
    }

    if (showMergeSuggestionsDialog) {
        MergeSuggestionsDialog(
            suggestions = mergeSuggestions,
            onDismiss = { showMergeSuggestionsDialog = false },
            onAcceptMerge = { suggestion ->
                scope.launch(Dispatchers.IO) {
                    store.mergePeople(suggestion.source.id, suggestion.target.id)
                }
                showUndoableSnackbar("Merged similar people")
            },
            onDismissSuggestion = { suggestion ->
                scope.launch(Dispatchers.IO) {
                    store.dismissMergeSuggestion(suggestion.source.id, suggestion.target.id, activeEngineId)
                }
            }
        )
    }

    editingRelationsFor?.let { target ->
        ManageRelationsDialog(
            person = target,
            allPeople = allPeople,
            existingRelations = personRelations,
            onDismiss = { editingRelationsFor = null },
            onAddRelation = { otherId, typeKey, customLabel ->
                scope.launch(Dispatchers.IO) {
                    store.upsertPersonRelation(
                        fromPersonId = target.id,
                        toPersonId = otherId,
                        relationType = typeKey,
                        label = customLabel
                    )
                }
            },
            onDeleteRelation = { relId ->
                scope.launch(Dispatchers.IO) { store.deletePersonRelation(relId) }
            }
        )
    }

    editingFactsFor?.let { target ->
        ManageFactsDialog(
            person = target,
            existingFacts = personFacts,
            onDismiss = { editingFactsFor = null },
            onAddFact = { key, value ->
                scope.launch(Dispatchers.IO) { store.addPersonFact(target.id, key, value) }
            },
            onDeleteFact = { factId ->
                scope.launch(Dispatchers.IO) { store.deletePersonFact(factId) }
            }
        )
    }
}

@Composable
private fun rememberAutoHideGridFilterRow(
    gridState: LazyGridState,
    enabled: Boolean,
    resetKey: Any? = Unit
): Boolean {
    var isVisible by remember(gridState) { mutableStateOf(true) }
    LaunchedEffect(gridState, enabled, resetKey) {
        isVisible = true
        if (!enabled) return@LaunchedEffect
        var prevIndex = gridState.firstVisibleItemIndex
        var prevOffset = gridState.firstVisibleItemScrollOffset
        snapshotFlow {
            Triple(gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset, gridState.isScrollInProgress)
        }.distinctUntilChanged().collect { (curIndex, curOffset, isScrolling) ->
            isVisible = when {
                curIndex == 0 && curOffset <= 12 -> true
                !isScrolling -> isVisible
                curIndex > prevIndex || (curIndex == prevIndex && curOffset > prevOffset + 24) -> false
                curIndex < prevIndex || (curIndex == prevIndex && curOffset < prevOffset - 24) -> true
                else -> isVisible
            }
            prevIndex = curIndex
            prevOffset = curOffset
        }
    }
    return isVisible
}

@Composable
private fun PeopleGridView(
    activeTab: PeopleTab,
    onSelectTab: (PeopleTab) -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    extraMatchedIds: Set<String>,
    isVoiceListening: Boolean,
    onToggleVoice: () -> Unit,
    people: List<PersonSummary>,
    hiddenCount: Int,
    mergeSuggestionCount: Int,
    recentCorrections: List<CorrectionEntry>,
    onUndoLast: () -> Unit,
    onOpenMergeSuggestions: () -> Unit,
    onBack: () -> Unit,
    onOpenIndexStatus: () -> Unit,
    onOpenPerson: (PersonSummary) -> Unit
) {
    val gridState = rememberLazyGridState()
    val historyListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showGridBackToTop by remember { derivedStateOf { gridState.firstVisibleItemIndex > 4 } }
    val showHistoryBackToTop by remember { derivedStateOf { historyListState.firstVisibleItemIndex > 2 } }
    val showHomeFilterRow = rememberAutoHideGridFilterRow(
        gridState = gridState,
        enabled = activeTab == PeopleTab.HOME,
        resetKey = activeTab
    )

    var selectedCategory by remember { mutableStateOf("all") }
    val hasPets = remember(people) { people.any { it.isPet } }
    val filtered = remember(people, searchQuery, extraMatchedIds, selectedCategory, activeTab) {
        val byCat = if (activeTab != PeopleTab.HOME) {
            people
        } else {
            when (selectedCategory) {
                "people" -> people.filterNot { it.isPet }
                "pets" -> people.filter { it.isPet }
                else -> people
            }
        }
        val q = searchQuery.trim()
        if (q.isEmpty()) byCat
        else byCat.filter {
            it.displayName.contains(q, ignoreCase = true) ||
                it.id in extraMatchedIds ||
                (it.isMe && q.equals("me", ignoreCase = true)) ||
                (it.isPet && (q.equals("pet", ignoreCase = true) || q.equals("pets", ignoreCase = true) ||
                    (it.petSpecies.isNotBlank() && it.petSpecies.contains(q, ignoreCase = true))))
        }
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

            // Search + Voice (searches names, relations like "my sister", and facts/nicknames)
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

            AnimatedVisibility(
                visible = showHomeFilterRow && activeTab == PeopleTab.HOME && (hasPets || mergeSuggestionCount > 0),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                CenteredScrollablePillRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    spacing = 8.dp,
                    outlinedRow = false
                ) {
                    if (hasPets) {
                        PeopleMinimalPill(
                            label = "All",
                            selected = selectedCategory == "all",
                            onClick = { selectedCategory = "all" }
                        )
                        PeopleMinimalPill(
                            label = "People",
                            selected = selectedCategory == "people",
                            onClick = { selectedCategory = if (selectedCategory == "people") "all" else "people" }
                        )
                        PeopleMinimalPill(
                            label = "Pets",
                            selected = selectedCategory == "pets",
                            onClick = { selectedCategory = if (selectedCategory == "pets") "all" else "pets" }
                        )
                    }
                    if (mergeSuggestionCount > 0) {
                        PeopleMinimalPill(
                            label = "Merge suggestions ($mergeSuggestionCount)",
                            selected = false,
                            onClick = onOpenMergeSuggestions
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))

            if (activeTab == PeopleTab.HISTORY) {
                if (recentCorrections.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = PEOPLE_FLOATING_BAR_CLEARANCE),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(38.dp)
                            )
                            Text(
                                text = "No recent edits",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    val dateFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
                    Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = historyListState,
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = PEOPLE_FLOATING_BAR_CLEARANCE + 16.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(recentCorrections, key = { it.id }) { entry ->
                            val isLatest = entry.id == recentCorrections.firstOrNull()?.id
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.description,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = dateFmt.format(Date(entry.createdAt)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (isLatest) {
                                        PeopleMinimalPill(
                                            label = "Undo",
                                            selected = true,
                                            onClick = onUndoLast
                                        )
                                    }
                                }
                            }
                        }
                    }
                    HomeFastScrollbar(
                        listState = historyListState,
                        topContentPadding = 4.dp,
                        bottomContentPadding = PEOPLE_FLOATING_BAR_CLEARANCE + 16.dp,
                        thumbColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    }
                }
            } else if (filtered.isEmpty()) {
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
                val peopleFastScrollSections = remember(filtered) {
                    val out = ArrayList<FastScrollSection>()
                    var lastLabel: String? = null
                    filtered.forEachIndexed { idx, p ->
                        val label = when {
                            p.isMe -> "Me"
                            p.displayName.isNotBlank() -> p.displayName.first().uppercaseChar().toString()
                            else -> "#"
                        }
                        if (label != lastLabel) {
                            out.add(FastScrollSection(itemIndex = idx, label = label))
                            lastLabel = label
                        }
                    }
                    out
                }
                Box(modifier = Modifier.fillMaxSize()) {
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
                                text = when {
                                    person.displayName.isNotBlank() && person.isMe -> "${person.displayName} · Me"
                                    person.isMe -> "Me"
                                    person.displayName.isNotBlank() -> person.displayName
                                    else -> "Add name"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (person.isNamed || person.isMe) FontWeight.Medium else FontWeight.Normal,
                                color = if (person.isNamed || person.isMe) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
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
                HomeFastGridScrollbar(
                    gridState = gridState,
                    thumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    sections = peopleFastScrollSections
                )
                }
            }
        }

        CollectionBackToTopButton(
            visible = if (activeTab == PeopleTab.HISTORY) showHistoryBackToTop else showGridBackToTop,
            onClick = {
                scope.launch {
                    if (activeTab == PeopleTab.HISTORY) historyListState.scrollToItem(0)
                    else gridState.scrollToItem(0)
                }
            },
            bottomPadding = PEOPLE_FLOATING_BAR_CLEARANCE + 8.dp
        )

        PeopleFloatingNavigationBar(
            current = activeTab,
            hiddenBadgeCount = hiddenCount,
            onSelect = onSelectTab,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp, vertical = 12.dp)
        )
    }
}

@Composable
private fun PersonDetailView(
    person: PersonSummary,
    faces: List<StoredFace>,
    mediaUris: Set<String>,
    relations: List<PersonRelation>,
    facts: List<PersonFact>,
    coAppearances: List<CoAppearanceSummary>,
    soloMediaUris: Set<String>,
    groupMediaUris: Set<String>,
    hasUndoHistory: Boolean,
    photoByUri: Map<String, MediaItem>,
    gridColumns: Int,
    loadSharedUris: suspend (String, Boolean) -> Set<String>,
    onBack: () -> Unit,
    onOpenPhoto: (MediaItem, List<MediaItem>) -> Unit,
    onOpenPerson: (String) -> Unit,
    onRename: () -> Unit,
    onMerge: () -> Unit,
    onToggleMe: () -> Unit,
    onTogglePet: () -> Unit,
    onManageRelations: () -> Unit,
    onManageFacts: () -> Unit,
    onUndoLast: () -> Unit,
    onToggleHidden: () -> Unit,
    onSetCover: (StoredFace) -> Unit,
    onRemoveFace: (StoredFace) -> Unit
) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val showBackToTop by remember { derivedStateOf { gridState.firstVisibleItemIndex > 6 } }
    val showDetailFilterRow = rememberAutoHideGridFilterRow(
        gridState = gridState,
        enabled = true,
        resetKey = person.id
    )
    var menuExpanded by remember { mutableStateOf(false) }
    var actionFace by remember { mutableStateOf<StoredFace?>(null) }
    var detailTab by remember(person.id) { mutableStateOf(PersonDetailTab.PHOTOS) }
    var photoFilter by remember(person.id) { mutableStateOf(PersonPhotoFilter.ALL) }
    var selectedCoPersonId by remember(person.id) { mutableStateOf<String?>(null) }
    var exactComboOnly by remember(person.id) { mutableStateOf(false) }
    var sharedUrisWithSelected by remember(person.id) { mutableStateOf<Set<String>?>(null) }

    LaunchedEffect(selectedCoPersonId, exactComboOnly, person.id) {
        val coId = selectedCoPersonId
        sharedUrisWithSelected = if (coId == null) null else loadSharedUris(coId, exactComboOnly)
    }

    val orderedItems = remember(faces, mediaUris, photoByUri, photoFilter, soloMediaUris, groupMediaUris, sharedUrisWithSelected) {
        val faceBacked = faces.mapNotNull { face -> photoByUri[face.mediaUri]?.let { face to it } }
            .distinctBy { it.second.uri }
        val base = if (faceBacked.isNotEmpty()) {
            faceBacked
        } else {
            mediaUris.mapNotNull { uri ->
                photoByUri[uri]?.let { item ->
                    StoredFace(
                        mediaUri = uri,
                        faceIndex = 0,
                        clusterId = person.id,
                        embedding = FloatArray(0),
                        personId = person.id,
                        boxLeft = 0f,
                        boxTop = 0f,
                        boxRight = 1f,
                        boxBottom = 1f,
                        confidence = person.petConfidence,
                        engineId = person.engineId
                    ) to item
                }
            }
        }
        val byCo = sharedUrisWithSelected?.let { allowed -> base.filter { it.second.uri in allowed } } ?: base
        when (photoFilter) {
            PersonPhotoFilter.ALL -> byCo
            PersonPhotoFilter.SOLO -> byCo.filter { it.second.uri in soloMediaUris }
            PersonPhotoFilter.GROUP -> byCo.filter { it.second.uri in groupMediaUris }
        }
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
                        text = when {
                            person.displayName.isNotBlank() && person.isMe -> "${person.displayName} · Me"
                            person.isMe -> "Me"
                            person.displayName.isNotBlank() -> person.displayName
                            else -> "Add name"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val petBadge = if (person.isPet) {
                        val sp = person.petSpecies.replaceFirstChar { it.uppercase() }
                        if (sp.isNotBlank()) "$sp · " else "Pet · "
                    } else ""
                    Text(
                        text = "$petBadge${orderedMedia.size} photos",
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
                            text = { Text(if (person.isMe) "Unmark as Me" else "Mark as Me") },
                            leadingIcon = { Icon(Icons.Outlined.Person, null) },
                            onClick = { menuExpanded = false; onToggleMe() }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    when {
                                        person.autoDetectedPet && person.petSpecies.isNotBlank() ->
                                            "Pet · ${person.petSpecies.replaceFirstChar { it.uppercase() }}"
                                        person.isPet -> "Remove pet label"
                                        else -> "Categorize as pet"
                                    }
                                )
                            },
                            leadingIcon = { Icon(Icons.Outlined.Face, null) },
                            onClick = { menuExpanded = false; onTogglePet() }
                        )
                        DropdownMenuItem(
                            text = { Text("Relationships") },
                            leadingIcon = { Icon(Icons.Outlined.Face, null) },
                            onClick = { menuExpanded = false; onManageRelations() }
                        )
                        DropdownMenuItem(
                            text = { Text("Notes & facts") },
                            leadingIcon = { Icon(Icons.Outlined.Description, null) },
                            onClick = { menuExpanded = false; onManageFacts() }
                        )
                        DropdownMenuItem(
                            text = { Text("Merge") },
                            leadingIcon = { Icon(Icons.Outlined.CompareArrows, null) },
                            onClick = { menuExpanded = false; onMerge() }
                        )
                        if (hasUndoHistory) {
                            DropdownMenuItem(
                                text = { Text("Undo last edit") },
                                leadingIcon = { Icon(Icons.Outlined.History, null) },
                                onClick = { menuExpanded = false; onUndoLast() }
                            )
                        }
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

            // Auto-hiding Centered Tabs (Photos | Faces) + Filter + Relationships + Facts Pill Strip
            AnimatedVisibility(
                visible = showDetailFilterRow,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    CenteredScrollablePillRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        spacing = 8.dp,
                        outlinedRow = false
                    ) {
                        PersonDetailTab.entries.forEach { tab ->
                            PeopleMinimalPill(
                                label = tab.label,
                                selected = detailTab == tab,
                                onClick = { detailTab = tab }
                            )
                        }
                        if (detailTab == PersonDetailTab.PHOTOS) {
                            PersonPhotoFilter.entries.forEach { f ->
                                PeopleMinimalPill(
                                    label = f.label,
                                    selected = photoFilter == f,
                                    onClick = { photoFilter = f }
                                )
                            }
                        }
                        relations.forEach { rel ->
                            PeopleMinimalPill(
                                label = "${rel.label} · ${rel.otherPersonName}",
                                selected = false,
                                onClick = { onOpenPerson(rel.toPersonId) }
                            )
                        }
                        facts.take(4).forEach { fact ->
                            PeopleMinimalPill(
                                label = "${fact.key}: ${fact.value}",
                                selected = false,
                                onClick = onManageFacts
                            )
                        }
                        PeopleMinimalPill(
                            label = "+ Relation",
                            selected = false,
                            onClick = onManageRelations
                        )
                        PeopleMinimalPill(
                            label = "+ Note",
                            selected = false,
                            onClick = onManageFacts
                        )
                    }

                    // "Appears with" Co-Appearance Strip
                    if (coAppearances.isNotEmpty()) {
                        CenteredScrollablePillRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            spacing = 8.dp,
                            outlinedRow = false
                        ) {
                            Text(
                                text = "With",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                            coAppearances.forEach { co ->
                                val isSelected = selectedCoPersonId == co.person.id
                                val name = co.person.displayName.ifBlank { if (co.person.isMe) "Me" else "Unnamed" }
                                PeopleMinimalPill(
                                    label = "$name (${co.sharedPhotoCount})",
                                    selected = isSelected,
                                    onClick = {
                                        selectedCoPersonId = if (isSelected) null else co.person.id
                                        if (isSelected) exactComboOnly = false
                                    }
                                )
                            }
                            if (selectedCoPersonId != null) {
                                PeopleMinimalPill(
                                    label = "Just us",
                                    selected = exactComboOnly,
                                    onClick = { exactComboOnly = !exactComboOnly }
                                )
                            }
                        }
                    }
                }
            }

            if (orderedItems.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No matching photos",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                val detailFastScrollSections = remember(orderedItems) {
                    val monthFmt = SimpleDateFormat("MMM yyyy", Locale.getDefault())
                    val out = ArrayList<FastScrollSection>()
                    var lastLabel: String? = null
                    orderedItems.forEachIndexed { idx, (_, mediaItem) ->
                        val ts = mediaItem.dateTakenMillis.takeIf { it > 0L } ?: (mediaItem.dateAddedSeconds * 1000L)
                        val label = if (ts > 0L) monthFmt.format(Date(ts)) else ""
                        if (label.isNotBlank() && label != lastLabel) {
                            out.add(FastScrollSection(itemIndex = idx, label = label))
                            lastLabel = label
                        }
                    }
                    out
                }
                Box(modifier = Modifier.fillMaxSize()) {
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
                            if (detailTab == PersonDetailTab.FACES) {
                                PeopleFaceThumbnail(
                                    mediaUri = face.mediaUri,
                                    faceIndex = face.faceIndex,
                                    engineId = face.engineId,
                                    bounds = android.graphics.RectF(face.boxLeft, face.boxTop, face.boxRight, face.boxBottom),
                                    fallbackText = person.displayName,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                AsyncImage(
                                    model = item.uri,
                                    contentDescription = item.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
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
                HomeFastGridScrollbar(
                    gridState = gridState,
                    thumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    sections = detailFastScrollSections
                )
                }
            }
        }

        CollectionBackToTopButton(
            visible = showBackToTop,
            onClick = { scope.launch { gridState.scrollToItem(0) } },
            bottomPadding = 16.dp
        )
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
private fun MergeSuggestionsDialog(
    suggestions: List<MergeSuggestion>,
    onDismiss: () -> Unit,
    onAcceptMerge: (MergeSuggestion) -> Unit,
    onDismissSuggestion: (MergeSuggestion) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Possible duplicates", style = MaterialTheme.typography.titleMedium) },
        text = {
            if (suggestions.isEmpty()) {
                Text(
                    text = "No merge suggestions",
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    suggestions.take(4).forEach { s ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    SuggestionAvatar(s.target)
                                    Icon(
                                        imageVector = Icons.Outlined.CompareArrows,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    SuggestionAvatar(s.source)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PeopleMinimalPill(
                                        label = "Merge",
                                        selected = true,
                                        onClick = { onAcceptMerge(s) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    PeopleMinimalPill(
                                        label = "Different",
                                        selected = false,
                                        onClick = { onDismissSuggestion(s) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
private fun SuggestionAvatar(person: PersonSummary) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(84.dp)) {
        PeopleFaceThumbnail(
            mediaUri = person.portraitUri,
            faceIndex = person.portraitFaceIndex,
            engineId = person.engineId,
            bounds = person.portraitBounds,
            fallbackText = person.displayName,
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = person.displayName.ifBlank { "Unnamed" },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "${person.faceCount}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManageRelationsDialog(
    person: PersonSummary,
    allPeople: List<PersonSummary>,
    existingRelations: List<PersonRelation>,
    onDismiss: () -> Unit,
    onAddRelation: (otherPersonId: String, relationType: String, customLabel: String) -> Unit,
    onDeleteRelation: (Long) -> Unit
) {
    val candidates = remember(allPeople, person.id) {
        allPeople.filter { it.id != person.id }.sortedByDescending { it.isMe }
    }
    var selectedOtherId by remember(candidates) { mutableStateOf(candidates.firstOrNull()?.id) }
    var selectedType by remember { mutableStateOf(PersonRelationType.SIBLING) }
    var customLabel by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Relationships", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existingRelations.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        existingRelations.forEach { rel ->
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "${rel.label} · ${rel.otherPersonName}",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    IconButton(
                                        onClick = { onDeleteRelation(rel.id) },
                                        modifier = Modifier.size(20.dp)
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Remove", modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                if (candidates.isEmpty()) {
                    Text(
                        text = "No other people",
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text("Related to", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(candidates.take(15), key = { it.id }) { other ->
                            val label = when {
                                other.isMe -> if (other.displayName.isNotBlank()) "${other.displayName} (Me)" else "Me"
                                other.displayName.isNotBlank() -> other.displayName
                                else -> "Unnamed"
                            }
                            PeopleMinimalPill(
                                label = label,
                                selected = selectedOtherId == other.id,
                                onClick = { selectedOtherId = other.id }
                            )
                        }
                    }
                    Text("Relationship", style = MaterialTheme.typography.labelMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PersonRelationType.entries.forEach { relType ->
                            PeopleMinimalPill(
                                label = relType.defaultLabel,
                                selected = selectedType == relType,
                                onClick = { selectedType = relType }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = customLabel,
                        onValueChange = { customLabel = it },
                        singleLine = true,
                        shape = RoundedCornerShape(22.dp),
                        placeholder = { Text("Label") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            if (candidates.isNotEmpty() && selectedOtherId != null) {
                TextButton(
                    onClick = {
                        onAddRelation(
                            selectedOtherId!!,
                            selectedType.key,
                            customLabel.trim().ifBlank { selectedType.defaultLabel }
                        )
                        customLabel = ""
                    }
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManageFactsDialog(
    person: PersonSummary,
    existingFacts: List<PersonFact>,
    onDismiss: () -> Unit,
    onAddFact: (key: String, value: String) -> Unit,
    onDeleteFact: (Long) -> Unit
) {
    val presetKeys = listOf("Nickname", "Birthday", "Work", "Location", "Note")
    var selectedKey by remember { mutableStateOf("Nickname") }
    var factValue by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "Notes · ${person.displayName.ifBlank { "Person" }}",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existingFacts.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        existingFacts.forEach { fact ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${fact.key}: ${fact.value}",
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onDeleteFact(fact.id) },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Delete", modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presetKeys.forEach { key ->
                        PeopleMinimalPill(
                            label = key,
                            selected = selectedKey == key,
                            onClick = { selectedKey = key }
                        )
                    }
                }

                OutlinedTextField(
                    value = factValue,
                    onValueChange = { factValue = it },
                    singleLine = true,
                    shape = RoundedCornerShape(22.dp),
                    placeholder = { Text("Add $selectedKey") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = factValue.isNotBlank(),
                onClick = {
                    onAddFact(selectedKey, factValue.trim())
                    factValue = ""
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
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
