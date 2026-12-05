package com.amresalehin.emregallery.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.asImageBitmap
import com.amresalehin.emregallery.face.FaceEngineRegistry
import com.amresalehin.emregallery.face.FaceThumbnailHelper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.EnteFaceConstants
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.face.FaceStoreEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.draw.alpha
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.face.FaceProcessingCoordinator
import com.amresalehin.emregallery.face.PersonSummary
import com.amresalehin.emregallery.face.ReviewSuggestion
import java.util.Locale

private data class PeopleScreenSnapshot(
    val people: List<PersonSummary>,
    val hiddenPeople: List<PersonSummary>,
    val suggestions: List<ReviewSuggestion>,
    val mediaIndex: Map<String, com.amresalehin.emregallery.face.PersonMediaIndex>
)

/** A stable initial key for named people; unnamed/invalid names share the final # group. */
internal fun peopleInitialKey(person: PersonSummary): String {
    if (!person.isNamed) return "#"
    val first = person.displayName.trim().firstOrNull { !it.isWhitespace() } ?: return "#"
    return if (first.isLetterOrDigit()) first.uppercaseChar().toString() else "#"
}

/** Sorts the complete filtered list before optional grouping is applied. */
internal fun sortPeopleSummaries(
    people: List<PersonSummary>,
    sortBy: String,
    sortDirection: String = if (sortBy == "count") "desc" else "asc"
): List<PersonSummary> = when (sortBy) {
    "initial" -> {
        val namedPeople = people.filter { peopleInitialKey(it) != "#" }
        val unnamedPeople = people.filter { peopleInitialKey(it) == "#" }
        val namedComparator = if (sortDirection == "desc") {
            compareByDescending<PersonSummary> { peopleInitialKey(it) }
                .thenByDescending { it.displayName.trim().lowercase(Locale.getDefault()) }
                .thenByDescending { it.faceCount }
        } else {
            compareBy<PersonSummary> { peopleInitialKey(it) }
                .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
                .thenByDescending { it.faceCount }
        }
        namedPeople.sortedWith(namedComparator) +
            unnamedPeople.sortedWith(
                compareByDescending<PersonSummary> { it.faceCount }
                    .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
            )
    }
    else -> {
        if (sortDirection == "asc") {
            people.sortedWith(
                compareBy<PersonSummary> { it.faceCount }
                    .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
                    .thenBy { it.id }
            )
        } else {
            people.sortedWith(
                compareByDescending<PersonSummary> { it.faceCount }
                    .thenBy { it.displayName.trim().lowercase(Locale.getDefault()) }
                    .thenBy { it.id }
            )
        }
    }
}

/** Returns initial groups in the active initial-sort direction; unnamed people stay under #. */
internal fun groupPeopleByInitial(
    people: List<PersonSummary>,
    sortBy: String = "count",
    sortDirection: String = if (sortBy == "count") "desc" else "asc"
): List<Pair<String, List<PersonSummary>>> {
    val grouped = people.groupBy(::peopleInitialKey)
    val namedKeys = grouped.keys.filter { it != "#" }
    val orderedNamedKeys = if (sortBy == "initial" && sortDirection == "desc") {
        namedKeys.sortedDescending()
    } else {
        namedKeys.sorted()
    }
    val orderedKeys = orderedNamedKeys + if ("#" in grouped) listOf("#") else emptyList()
    return orderedKeys.mapNotNull { initial ->
        grouped[initial]?.let { initial to it }
    }
}

/** Group-dot anchors matching the exact full-span header indices in the People LazyGrid. */
internal fun buildPeopleGroupFastScrollSections(
    groups: List<Pair<String, List<PersonSummary>>>
): List<FastScrollSection> = buildGroupedFastScrollSections(
    groups.map { (initial, members) -> initial to members.size }
)

/** Sort-value pill anchors matching the exact cells and optional headers in the People LazyGrid. */
internal fun buildPeopleSortPreviewSections(
    people: List<PersonSummary>,
    groupedByInitials: Boolean,
    initialGroups: List<Pair<String, List<PersonSummary>>>,
    sortBy: String
): List<FastScrollSection> {
    val visibleGroups = if (groupedByInitials) {
        initialGroups
    } else {
        listOf("" to people)
    }
    val sections = ArrayList<FastScrollSection>(people.size)
    var itemIndex = 0

    visibleGroups.forEach { (initial, members) ->
        if (groupedByInitials && initial.isNotBlank()) {
            itemIndex++ // The full-span initial header is a LazyGrid item.
        }
        members.forEach { person ->
            val label = if (sortBy == "count") {
                val suffix = if (person.faceCount == 1) "face" else "faces"
                "${person.faceCount} $suffix"
            } else {
                peopleInitialKey(person)
            }
            sections += FastScrollSection(itemIndex = itemIndex, label = label)
            itemIndex++
        }
    }
    return sections
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleScreen(
    media: List<MediaItem>,
    onBack: () -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenIndexStatus: () -> Unit,
    initialPersonId: String? = null,
    isVisible: Boolean = true
) {
    val context = LocalContext.current
    val store = remember { FaceClusterStore(context.applicationContext) }
    val photoByUri = remember(media) { media.filterNot { it.isVideo }.associateBy { it.uri } }

    var selectedEngineId by remember { mutableStateOf(FaceRecognitionSettings.getActiveEngine(context)) }
    var allPeople by remember { mutableStateOf(emptyList<PersonSummary>()) }
    var hiddenPeople by remember { mutableStateOf(emptyList<PersonSummary>()) }
    var pendingSuggestions by remember { mutableStateOf(emptyList<ReviewSuggestion>()) }
    var personMediaIndex by remember { mutableStateOf<Map<String, com.amresalehin.emregallery.face.PersonMediaIndex>>(emptyMap()) }
    val reloadScope = rememberCoroutineScope()
    var reloadGeneration by remember { mutableIntStateOf(0) }

    var selectedPersonId by remember(initialPersonId) { mutableStateOf<String?>(initialPersonId) }
    var searchQuery by remember { mutableStateOf("") }
    var showAllPeople by remember { mutableStateOf(false) }
    var peopleSortBy by remember { mutableStateOf("count") }
    var peopleSortDirection by remember { mutableStateOf("desc") }
    var peopleGroupByInitials by remember { mutableStateOf(false) }
    var showPeopleViewOptions by remember { mutableStateOf(false) }
    var engineDropdownExpanded by remember { mutableStateOf(false) }
    var showAvatarPicker by remember { mutableStateOf(false) }
    val peopleGridState = rememberLazyGridState()

    val isProcessingActive by FaceProcessingCoordinator.isProcessingActive.collectAsStateWithLifecycle()
    val isBusy = isProcessingActive || FaceProcessingCoordinator.isBusy(context)

    fun setEngine(target: String) {
        if (FaceProcessingCoordinator.isBusy(context)) return
        selectedEngineId = target
        FaceRecognitionSettings.setActiveEngine(context, target)
        FaceEngineRegistry.setActiveEngine(target)
        FaceStoreEvents.notifyAllUpdated()
    }

    // Dialog states
    var renamePersonId by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var personToMerge by remember { mutableStateOf<PersonSummary?>(null) }
    var selectedTargetMergeId by remember { mutableStateOf<String?>(null) }
    var personMenuExpanded by remember { mutableStateOf(false) }
    var selectedMediaForAction by remember { mutableStateOf<MediaItem?>(null) }

    fun reload() {
        reloadGeneration += 1
        val request = reloadGeneration
        val engineId = selectedEngineId
        val availableUris = photoByUri.keys.toList()
        reloadScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                PeopleScreenSnapshot(
                    people = store.personSummaries(includeHidden = false, engineId = engineId),
                    hiddenPeople = store.personSummaries(includeHidden = true, engineId = engineId).filter { it.isHidden },
                    suggestions = store.getPendingSuggestions(engineId = engineId),
                    mediaIndex = store.personMediaIndex(engineId, availableUris)
                )
            }
            if (request == reloadGeneration && engineId == selectedEngineId) {
                allPeople = snapshot.people
                hiddenPeople = snapshot.hiddenPeople
                pendingSuggestions = snapshot.suggestions
                personMediaIndex = snapshot.mediaIndex
            }
        }
    }

    LaunchedEffect(selectedEngineId) {
        if (initialPersonId == null) {
            selectedPersonId = null
        }
    }

    LaunchedEffect(selectedEngineId, photoByUri) {
        reload()
        kotlinx.coroutines.coroutineScope {
            launch { FaceStoreEvents.peopleUpdates.collect { reload() } }
            launch { FaceStoreEvents.mediaUpdates.collect { reload() } }
        }
    }

    val minimumGroupFaces = FaceRecognitionSettings.minGroupFaces(context, selectedEngineId)
    val visiblePeople = remember(allPeople, personMediaIndex, photoByUri, minimumGroupFaces, selectedEngineId, showAllPeople) {
        allPeople.mapNotNull { person ->
            val index = personMediaIndex[person.id]
            val count = index?.faceCount ?: 0
            if (!showAllPeople && count < minimumGroupFaces && !person.isNamed) null
            else person.copy(
                faceCount = count,
                sampleUri = person.sampleUri?.takeIf { it in photoByUri } ?: index?.mediaUris?.firstOrNull()
            )
        }.sortedWith(compareByDescending<PersonSummary> { it.faceCount }
            .thenBy { it.displayName.lowercase(Locale.getDefault()) })
    }

    val selectedPerson = remember(visiblePeople, allPeople, selectedPersonId) {
        selectedPersonId?.let { id ->
            allPeople.firstOrNull { it.id == id } ?: visiblePeople.firstOrNull { it.id == id }
                ?: run {
                    val pName = store.getPersonName(id)
                    val sampleUri = store.facesForCluster(id, selectedEngineId).firstOrNull()?.mediaUri
                    PersonSummary(
                        id = id,
                        displayName = pName,
                        isNamed = pName.isNotBlank() && !pName.equals("Unknown", ignoreCase = true),
                        faceCount = 0,
                        sampleUri = sampleUri,
                        engineId = selectedEngineId
                    )
                }
        }
    }

    val matchingPeople = remember(visiblePeople, searchQuery) {
        if (searchQuery.isBlank()) visiblePeople
        else visiblePeople.filter { it.displayName.contains(searchQuery.trim(), ignoreCase = true) }
    }

    val sortedMatchingPeople = remember(matchingPeople, peopleSortBy, peopleSortDirection) {
        sortPeopleSummaries(matchingPeople, peopleSortBy, peopleSortDirection)
    }
    val peopleInitialGroups = remember(
        sortedMatchingPeople,
        peopleGroupByInitials,
        peopleSortBy,
        peopleSortDirection
    ) {
        if (peopleGroupByInitials) {
            groupPeopleByInitial(sortedMatchingPeople, peopleSortBy, peopleSortDirection)
        } else {
            emptyList()
        }
    }
    val peopleScrollbarSections = remember(peopleGroupByInitials, peopleInitialGroups) {
        if (peopleGroupByInitials) {
            buildPeopleGroupFastScrollSections(peopleInitialGroups)
        } else {
            emptyList()
        }
    }
    val peopleScrollbarPreviewSections = remember(
        sortedMatchingPeople,
        peopleGroupByInitials,
        peopleInitialGroups,
        peopleSortBy
    ) {
        buildPeopleSortPreviewSections(
            people = sortedMatchingPeople,
            groupedByInitials = peopleGroupByInitials,
            initialGroups = peopleInitialGroups,
            sortBy = peopleSortBy
        )
    }

    val detailMedia = remember(selectedPersonId, photoByUri, personMediaIndex, selectedEngineId, reloadGeneration) {
        selectedPersonId?.let { id ->
            val urisFromIndex = personMediaIndex[id]?.mediaUris.orEmpty()
            val uris = if (urisFromIndex.isNotEmpty()) {
                urisFromIndex
            } else {
                store.facesForCluster(id, selectedEngineId).map { it.mediaUri }.toSet()
            }
            uris.mapNotNull { photoByUri[it] }
                .distinctBy { it.uri }
                .sortedByDescending { it.dateTakenMillis.takeIf { d -> d > 0 } ?: it.dateAddedSeconds * 1000L }
        }.orEmpty()
    }

    val dayGroups = remember(detailMedia) {
        groupMediaByDay(detailMedia)
    }

    val collapsedDayKeys = remember(selectedPersonId) { mutableStateListOf<Long>() }

    BackHandler(enabled = isVisible && selectedPersonId != null) {
        if (initialPersonId != null && selectedPersonId == initialPersonId) {
            onBack()
        } else {
            selectedPersonId = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (selectedPersonId == null) {
            // Top App Bar / Search Bar (Matching Image 3)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.Default.ArrowBack,
                        contentDescription = "Back to albums"
                    )
                }

                // Wide search pill with the active face-recognition engine selector inside it.
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 14.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        androidx.compose.foundation.text.BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            decorationBox = { innerTextField ->
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        "People and pets",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                innerTextField()
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Clear search",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .width(1.dp)
                                .height(24.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                        )

                        // The engine selector stays within the search surface; its menu
                        // continues to use the existing active-engine switching logic.
                        Box {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                ),
                                modifier = Modifier
                                    .clickable(enabled = !isBusy) {
                                        engineDropdownExpanded = true
                                    }
                                    .alpha(if (!isBusy) 1.0f else 0.5f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = if (selectedEngineId == EnteFaceConstants.ENGINE_ID) {
                                            "YOLO5Face"
                                        } else {
                                            "Buffalo-L"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    Icon(
                                        Icons.Default.KeyboardArrowDown,
                                        contentDescription = "Select engine",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = engineDropdownExpanded && !isBusy,
                                onDismissRequest = { engineDropdownExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Buffalo-L") },
                                    enabled = !isBusy,
                                    trailingIcon = if (selectedEngineId == BuffaloLFaceEngine.ENGINE_ID) {
                                        {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        engineDropdownExpanded = false
                                        setEngine(BuffaloLFaceEngine.ENGINE_ID)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("YOLO5Face + MobileFaceNet") },
                                    enabled = !isBusy,
                                    trailingIcon = if (selectedEngineId == EnteFaceConstants.ENGINE_ID) {
                                        {
                                            Icon(
                                                Icons.Default.Check,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        engineDropdownExpanded = false
                                        setEngine(EnteFaceConstants.ENGINE_ID)
                                    }
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = { showPeopleViewOptions = true },
                    modifier = Modifier
                        .size(40.dp)
                        .then(Modifier)
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "People view options",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Main People Grid: Clean 3 columns, no photo counts, names shown only if configured
            if (sortedMatchingPeople.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            Icons.Default.Face,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (searchQuery.isBlank()) "No face groups found yet" else "No matching people",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = if (searchQuery.isBlank()) "Scan photos in Index Status to identify people and group their faces." else "Try another name or clear your search.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (searchQuery.isBlank()) {
                            Button(onClick = onOpenIndexStatus) {
                                Text("Open Index Status")
                            }
                        } else {
                            TextButton(onClick = { searchQuery = "" }) {
                                Text("Clear search")
                            }
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxSize()) {
                    LazyVerticalGrid(
                        state = peopleGridState,
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp)
                    ) {
                        if (peopleGroupByInitials) {
                            peopleInitialGroups.forEach { (initial, people) ->
                                item(
                                    key = "people_initial_header_$initial",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    Text(
                                        text = initial,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 2.dp, bottom = 2.dp),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                gridItems(people, key = { it.id }) { person ->
                                    PeopleGridItem(person = person) {
                                        selectedPersonId = person.id
                                    }
                                }
                            }
                        } else {
                            gridItems(sortedMatchingPeople, key = { it.id }) { person ->
                                PeopleGridItem(person = person) {
                                    selectedPersonId = person.id
                                }
                            }
                        }
                    }
                    HomeFastGridScrollbar(
                        gridState = peopleGridState,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        sections = peopleScrollbarSections,
                        previewSections = peopleScrollbarPreviewSections
                    )
                }
            }
        } else {
            // Selected Person Own Page (Matching Image 2)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                IconButton(
                    onClick = {
                        if (initialPersonId != null && selectedPersonId == initialPersonId) {
                            onBack()
                        } else {
                            selectedPersonId = null
                        }
                    }
                ) {
                    Icon(
                        Icons.Default.ArrowBack,
                        contentDescription = "Back to people"
                    )
                }

                // Search in person pill
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Search in ${if (selectedPerson?.isNamed == true) selectedPerson.displayName else "Person"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 3-dots overflow menu (Merge, Hide, etc.)
                Box {
                    IconButton(onClick = { personMenuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Person options")
                    }
                    DropdownMenu(
                        expanded = personMenuExpanded,
                        onDismissRequest = { personMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Merge with someone") },
                            leadingIcon = { Icon(Icons.Default.MergeType, contentDescription = null) },
                            onClick = {
                                personMenuExpanded = false
                                personToMerge = selectedPerson
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (selectedPerson?.isHidden == true) "Restore person" else "Hide person") },
                            leadingIcon = {
                                Icon(
                                    if (selectedPerson?.isHidden == true) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                personMenuExpanded = false
                                if (selectedPerson != null) {
                                    reloadScope.launch(Dispatchers.IO) {
                                        store.setPersonHidden(selectedPerson.id, !selectedPerson.isHidden)
                                        reload()
                                    }
                                    if (!selectedPerson.isHidden) selectedPersonId = null
                                }
                            }
                        )
                    }
                }
            }

            // Person Profile Header (Matching Image 2)
            if (selectedPerson != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Circular avatar with camera picker badge
                    Box(contentAlignment = Alignment.BottomEnd) {
                        PersonAvatar(person = selectedPerson, size = 90.dp)
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface),
                            modifier = Modifier
                                .size(32.dp)
                                .clickable { showAvatarPicker = true }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.PhotoCamera,
                                    contentDescription = "Pick avatar",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(18.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (selectedPerson.isNamed) selectedPerson.displayName else "Add name",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (selectedPerson.isNamed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable {
                                    renamePersonId = selectedPerson.id
                                    renameValue = if (selectedPerson.isNamed) selectedPerson.displayName else ""
                                }
                            )
                            Spacer(Modifier.width(6.dp))
                            IconButton(
                                onClick = {
                                    renamePersonId = selectedPerson.id
                                    renameValue = if (selectedPerson.isNamed) selectedPerson.displayName else ""
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = "Edit name",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Text(
                            text = "${java.text.NumberFormat.getInstance().format(detailMedia.size)} ${if (detailMedia.size == 1) "photo" else "photos"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Photos grouped by date headers ("Today", "Yesterday", "Sunday", etc.) matching Image 2
            if (detailMedia.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "No photos in this group",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    dayGroups.forEach { group ->
                        val isCollapsed = group.dayKey in collapsedDayKeys
                        item(key = "header_${group.dayKey}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (isCollapsed) collapsedDayKeys.remove(group.dayKey)
                                        else collapsedDayKeys.add(group.dayKey)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = group.dayLabel,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                IconButton(
                                    onClick = {
                                        if (isCollapsed) collapsedDayKeys.remove(group.dayKey)
                                        else collapsedDayKeys.add(group.dayKey)
                                    },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isCollapsed) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                        contentDescription = if (isCollapsed) "Expand group" else "Collapse group",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }

                        if (!isCollapsed) {
                            val chunkedRows = group.items.chunked(3)
                            items(chunkedRows.size, key = { rowIndex -> "row_${group.dayKey}_$rowIndex" }) { rowIndex ->
                                val rowItems = chunkedRows[rowIndex]
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 2.dp, vertical = 1.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    for (col in 0 until 3) {
                                        val item = rowItems.getOrNull(col)
                                        if (item != null) {
                                            Box(modifier = Modifier.weight(1f).aspectRatio(1f)) {
                                                val context = LocalContext.current
                                                AsyncImage(
                                                    model = remember(item.uri, context) {
                                                        ThumbnailUtils.buildThumbnailRequest(context, item.uri)
                                                    },
                                                    contentDescription = item.name,
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .clickable { onOpenMedia(item) },
                                                    contentScale = ContentScale.Crop
                                                )
                                            }
                                        } else {
                                            Spacer(modifier = Modifier.weight(1f))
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

    // People view options use the same modal-sheet/card visual language as Home.
    if (showPeopleViewOptions && selectedPersonId == null) {
        PeopleViewOptionsBottomSheet(
            groupByInitials = peopleGroupByInitials,
            sortBy = peopleSortBy,
            sortDirection = peopleSortDirection,
            onApply = { groupByInitials, sortBy, sortDirection ->
                peopleGroupByInitials = groupByInitials
                peopleSortBy = sortBy
                peopleSortDirection = sortDirection
                showPeopleViewOptions = false
            },
        )
    }

    // Avatar Picker Modal Bottom Sheet
    if (showAvatarPicker && selectedPerson != null) {
        ModalBottomSheet(
            onDismissRequest = { showAvatarPicker = false },
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(
                    text = "Choose profile photo",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Tap any photo to set it as this person's avatar",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    gridItems(detailMedia, key = { "avatar_${it.uri}" }) { mediaItem ->
                        val context = LocalContext.current
                        AsyncImage(
                            model = remember(mediaItem.uri, context) {
                                ThumbnailUtils.buildThumbnailRequest(context, mediaItem.uri)
                            },
                            contentDescription = "Select as avatar",
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    reloadScope.launch(Dispatchers.IO) {
                                        store.setPersonCover(selectedPerson.id, mediaItem.uri)
                                        reload()
                                    }
                                    showAvatarPicker = false
                                },
                            contentScale = ContentScale.Crop
                        )
                    }
                }
            }
        }
    }

    // Rename Person Dialog
    val currentRenamePersonId = renamePersonId
    if (currentRenamePersonId != null) {
        val targetId = currentRenamePersonId
        AlertDialog(
            onDismissRequest = { renamePersonId = null },
            title = { Text(if (renameValue.isBlank()) "Name this person" else "Rename person") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    singleLine = true,
                    label = { Text("Name") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanName = renameValue.trim()
                        val target = targetId
                        renamePersonId = null
                        if (cleanName.isNotBlank()) {
                            reloadScope.launch(Dispatchers.IO) {
                                store.renamePerson(target, cleanName)
                                reload()
                            }
                        }
                    },
                    enabled = renameValue.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamePersonId = null }) { Text("Cancel") }
            }
        )
    }

    // Merge People Dialog
    val currentPersonToMerge = personToMerge
    if (currentPersonToMerge != null) {
        val sourcePerson = currentPersonToMerge
        val mergeCandidates = visiblePeople.filter { it.id != sourcePerson.id }

        AlertDialog(
            onDismissRequest = { personToMerge = null },
            title = { Text("Merge with someone") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Select the person to combine with ${if (sourcePerson.isNamed) sourcePerson.displayName else "this person"}:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    mergeCandidates.forEach { candidate ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selectedTargetMergeId == candidate.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedTargetMergeId = candidate.id }
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedTargetMergeId == candidate.id,
                                    onClick = { selectedTargetMergeId = candidate.id }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (candidate.isNamed) candidate.displayName else "Unnamed (${candidate.faceCount} photos)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targetMerge = selectedTargetMergeId
                        if (targetMerge != null) {
                            val srcId = sourcePerson.id
                            selectedPersonId = targetMerge
                            personToMerge = null
                            selectedTargetMergeId = null
                            reloadScope.launch(Dispatchers.IO) {
                                store.mergePeople(srcId, targetMerge)
                                reload()
                            }
                        }
                    },
                    enabled = selectedTargetMergeId != null
                ) {
                    Text("Merge")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    personToMerge = null
                    selectedTargetMergeId = null
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Single Photo Action Dialog (Set Cover / Remove Face)
    val currentSelectedMediaForAction = selectedMediaForAction
    val currentSelectedPersonId = selectedPersonId
    if (currentSelectedMediaForAction != null && currentSelectedPersonId != null) {
        val activeMedia = currentSelectedMediaForAction
        val activePersonId = currentSelectedPersonId

        AlertDialog(
            onDismissRequest = { selectedMediaForAction = null },
            title = { Text("Photo options") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            val pId = activePersonId
                            val mUri = activeMedia.uri
                            selectedMediaForAction = null
                            reloadScope.launch(Dispatchers.IO) {
                                store.setPersonCover(pId, mUri)
                                reload()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Photo, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Use as representative cover")
                    }
                    TextButton(
                        onClick = {
                            val pId = activePersonId
                            val mUri = activeMedia.uri
                            val engId = selectedEngineId
                            selectedMediaForAction = null
                            reloadScope.launch(Dispatchers.IO) {
                                val faces = store.facesForMedia(mUri, engineId = engId)
                                faces.filter { it.personId == pId }.forEach { face ->
                                    store.removeFaceFromPerson(face.mediaUri, face.faceIndex, engineId = engId)
                                }
                                reload()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Remove face from this person")
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { selectedMediaForAction = null }) { Text("Close") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeopleViewOptionsBottomSheet(
    groupByInitials: Boolean,
    sortBy: String,
    sortDirection: String,
    onApply: (groupByInitials: Boolean, sortBy: String, sortDirection: String) -> Unit
) {
    var tempGroupByInitials by remember(groupByInitials) {
        mutableStateOf(groupByInitials)
    }
    var tempSortBy by remember(sortBy) {
        mutableStateOf(sortBy)
    }
    var tempSortDirection by remember(sortDirection) {
        mutableStateOf(sortDirection)
    }
    val applySelections = {
        onApply(tempGroupByInitials, tempSortBy, tempSortDirection)
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = applySelections,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = "Group By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleViewOptionCard(
                    label = "None",
                    icon = Icons.Default.Block,
                    selected = !tempGroupByInitials,
                    testTag = "people_group_none",
                    modifier = Modifier.weight(1f),
                    onClick = { tempGroupByInitials = false }
                )
                PeopleViewOptionCard(
                    label = "Initials",
                    icon = Icons.Default.TextFields,
                    selected = tempGroupByInitials,
                    testTag = "people_group_initials",
                    modifier = Modifier.weight(1f),
                    onClick = { tempGroupByInitials = true }
                )
            }

            Text(
                text = "Sort By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PeopleViewOptionCard(
                    label = "Count",
                    icon = Icons.Default.BarChart,
                    selected = tempSortBy == "count",
                    sortDirection = tempSortDirection,
                    testTag = "people_sort_count",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (tempSortBy == "count") {
                            tempSortDirection = if (tempSortDirection == "asc") "desc" else "asc"
                        } else {
                            tempSortBy = "count"
                            tempSortDirection = "desc"
                        }
                    },
                    onAscendingClick = {
                        tempSortBy = "count"
                        tempSortDirection = "asc"
                    },
                    onDescendingClick = {
                        tempSortBy = "count"
                        tempSortDirection = "desc"
                    }
                )
                PeopleViewOptionCard(
                    label = "Initial",
                    icon = Icons.Default.SortByAlpha,
                    selected = tempSortBy == "initial",
                    sortDirection = tempSortDirection,
                    testTag = "people_sort_initial",
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (tempSortBy == "initial") {
                            tempSortDirection = if (tempSortDirection == "asc") "desc" else "asc"
                        } else {
                            tempSortBy = "initial"
                            tempSortDirection = "asc"
                        }
                    },
                    onAscendingClick = {
                        tempSortBy = "initial"
                        tempSortDirection = "asc"
                    },
                    onDescendingClick = {
                        tempSortBy = "initial"
                        tempSortDirection = "desc"
                    }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = {
                        tempGroupByInitials = false
                        tempSortBy = "count"
                        tempSortDirection = "desc"
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("people_view_options_reset")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            Icons.Default.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Reset to Default",
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PeopleViewOptionCard(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    sortDirection: String? = null,
    onAscendingClick: (() -> Unit)? = null,
    onDescendingClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (selected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = modifier
            .height(82.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (selected && sortDirection == null) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selected",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    if (sortDirection != null && onAscendingClick != null && onDescendingClick != null) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.10f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)
                                    }
                                )
                                .padding(horizontal = 2.dp, vertical = 2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable(onClick = onAscendingClick),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowUpward,
                                    contentDescription = "Ascending",
                                    modifier = Modifier.size(14.dp),
                                    tint = if (selected && sortDirection == "asc") {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    }
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable(onClick = onDescendingClick),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ArrowDownward,
                                    contentDescription = "Descending",
                                    modifier = Modifier.size(14.dp),
                                    tint = if (selected && sortDirection == "desc") {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                    }
                                )
                            }
                        }
                    }
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PeopleGridItem(
    person: PersonSummary,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        PersonAvatar(person = person, size = 96.dp)
        if (person.isNamed && person.displayName.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = person.displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PersonAvatar(
    person: PersonSummary,
    size: androidx.compose.ui.unit.Dp = 88.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var faceBitmap by remember(person.id, person.portraitUri, person.portraitFaceIndex, person.sampleUri, person.engineId) {
        mutableStateOf<Bitmap?>(null)
    }

    LaunchedEffect(person.id, person.portraitUri, person.portraitFaceIndex, person.sampleUri, person.engineId) {
        val targetUri = person.portraitUri ?: person.sampleUri
        if (targetUri != null) {
            val crop = withContext(Dispatchers.IO) {
                val parsed = runCatching { Uri.parse(targetUri) }.getOrNull() ?: return@withContext null
                val fIdx = person.portraitFaceIndex ?: run {
                    val st = FaceClusterStore(context.applicationContext)
                    st.facesForCluster(person.id, person.engineId).firstOrNull()?.faceIndex ?: 0
                }
                FaceThumbnailHelper.getFaceCrop(
                    context = context,
                    uri = parsed,
                    faceIndex = fIdx,
                    engineId = person.engineId,
                    // Detector boxes tightly follow facial features; include the head and
                    // surrounding context in a square crop for a less zoomed avatar.
                    cropExpansion = 0.65f,
                    squareCrop = true
                )
            }
            faceBitmap = crop
        }
    }

    val currentFaceBitmap = faceBitmap
    if (currentFaceBitmap != null) {
        androidx.compose.foundation.Image(
            bitmap = currentFaceBitmap.asImageBitmap(),
            contentDescription = if (person.isNamed) person.displayName else "Person",
            modifier = modifier
                .size(size)
                .clip(CircleShape),
            contentScale = ContentScale.Crop
        )
    } else {
        Surface(
            modifier = modifier.size(size),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (person.isNamed && person.displayName.isNotBlank()) {
                    Text(
                        text = person.displayName.trim().take(1).uppercase(),
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = (size.value * 0.38f).sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    Icon(
                        Icons.Default.Face,
                        contentDescription = null,
                        modifier = Modifier.size(size * 0.45f),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
    }
}

