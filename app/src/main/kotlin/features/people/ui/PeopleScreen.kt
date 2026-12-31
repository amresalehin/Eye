@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.amresalehin.emre.people.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.gallery.home.HomeSlideSelectionController
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.testTag
import com.amresalehin.emre.core.catalog.RandomSortOrder
import com.amresalehin.emre.gallery.home.HomeViewOptionsBottomSheet
import com.amresalehin.emre.core.media.ThumbnailUtils
import com.amresalehin.emre.gallery.home.PrefetchUpcomingMediaThumbnails
import com.amresalehin.emre.gallery.home.SectionSelectAllHeader
import com.amresalehin.emre.gallery.home.normalizeHomeGridStyle
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import kotlin.math.roundToInt
import com.amresalehin.emre.gallery.home.rememberSlideSelectionGestureModifier
import com.amresalehin.emre.gallery.home.rememberSlideSelectionTargetModifier
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import com.amresalehin.emre.navigation.GalleryFloatingSnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.ui.EmreMicIcon
import com.amresalehin.emre.core.ui.rememberVoiceInputController
import com.amresalehin.emre.core.ui.shouldInterceptPeopleBack
import androidx.compose.foundation.lazy.LazyColumn
import com.amresalehin.emre.people.data.CoAppearanceSummary
import com.amresalehin.emre.people.data.CorrectionEntry
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import com.amresalehin.emre.people.data.FaceClusterStore
import com.amresalehin.emre.people.data.FaceRecognitionSettings
import com.amresalehin.emre.people.data.FaceStoreEvents
import com.amresalehin.emre.people.data.MergeSuggestion
import com.amresalehin.emre.people.data.PersonFact
import com.amresalehin.emre.people.data.PersonRelation
import com.amresalehin.emre.people.data.PersonRelationType
import com.amresalehin.emre.people.data.PersonReviewSuggestion
import com.amresalehin.emre.people.data.PersonSummary
import com.amresalehin.emre.people.data.StoredFace
import com.amresalehin.emre.backup.BackupRestoreEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.BoxWithConstraints
import com.amresalehin.emre.gallery.home.JustifiedMosaicRow
import com.amresalehin.emre.gallery.home.TrueMosaicRow
import com.amresalehin.emre.gallery.home.packTrueMosaicRows
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import com.amresalehin.emre.gallery.albums.CollectionSelectionTopBar
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable

private enum class PersonPhotoFilter(val label: String) {
    ALL("All"),
    SOLO("Solo"),
    GROUP("Group")
}

private enum class PeopleSortMode(val label: String) {
    COUNT("Most photos"),
    NAME("A–Z"),
    RECENT("Recent")
}

private enum class PersonDateFilter(val label: String) {
    ANY("Any date"),
    LAST_7("7 days"),
    LAST_30("30 days"),
    LAST_90("90 days"),
    THIS_YEAR("This year"),
    LAST_YEAR("Last year");

    fun matches(tsMillis: Long, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (this == ANY) return true
        if (tsMillis <= 0L) return false
        val dayMs = 86_400_000L
        return when (this) {
            ANY -> true
            LAST_7 -> tsMillis >= nowMillis - 7L * dayMs
            LAST_30 -> tsMillis >= nowMillis - 30L * dayMs
            LAST_90 -> tsMillis >= nowMillis - 90L * dayMs
            THIS_YEAR -> {
                val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
                val curYear = cal.get(Calendar.YEAR)
                cal.timeInMillis = tsMillis
                cal.get(Calendar.YEAR) == curYear
            }
            LAST_YEAR -> {
                val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
                val prevYear = cal.get(Calendar.YEAR) - 1
                cal.timeInMillis = tsMillis
                cal.get(Calendar.YEAR) == prevYear
            }
        }
    }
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
    gridStyle: String = "square",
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
    var hiddenPeople by remember(restoreVersion, activeEngineId) { mutableStateOf<List<PersonSummary>>(emptyList()) }
    var mergeSuggestions by remember(restoreVersion, activeEngineId) {
        mutableStateOf(store.getCachedMergeSuggestions(activeEngineId).orEmpty())
    }
    var isLoadingMergeSuggestions by remember(restoreVersion, activeEngineId) {
        mutableStateOf(store.getCachedMergeSuggestions(activeEngineId) == null)
    }
    var recentCorrections by remember(restoreVersion, activeEngineId) { mutableStateOf<List<CorrectionEntry>>(emptyList()) }
    val hasUndoHistory = recentCorrections.isNotEmpty()
    var queryMatchedPersonIds by remember { mutableStateOf<Set<String>?>(null) }

    var personFaces by remember(selectedPersonId, storeVersion, restoreVersion) {
        val cached = selectedPersonId?.let { store.getCachedFacesForPerson(it) }.orEmpty()
        mutableStateOf(cached)
    }
    var personMediaUris by remember(selectedPersonId, storeVersion, restoreVersion) {
        val cached = selectedPersonId?.let { store.getCachedFacesForPerson(it) }.orEmpty()
        mutableStateOf<Set<String>>(cached.mapTo(LinkedHashSet()) { it.mediaUri })
    }
    var personRelations by remember(selectedPersonId) { mutableStateOf<List<PersonRelation>>(emptyList()) }
    var personFacts by remember(selectedPersonId) { mutableStateOf<List<PersonFact>>(emptyList()) }
    var personCoAppearances by remember(selectedPersonId) { mutableStateOf<List<CoAppearanceSummary>>(emptyList()) }
    var coAppearancesLoadedFor by remember(selectedPersonId, storeVersion) { mutableStateOf<String?>(null) }
    var soloMediaUris by remember(selectedPersonId) { mutableStateOf<Set<String>>(emptySet()) }
    var groupMediaUris by remember(selectedPersonId) { mutableStateOf<Set<String>>(emptySet()) }
    var personReviewSuggestions by remember(selectedPersonId, restoreVersion, activeEngineId) {
        val cached = selectedPersonId?.let { store.getCachedReviewSuggestionsForPerson(it, activeEngineId) }.orEmpty()
        mutableStateOf(cached)
    }
    var isLoadingPersonReviewSuggestions by remember(selectedPersonId, restoreVersion, activeEngineId) {
        val hasCached = selectedPersonId?.let { store.getCachedReviewSuggestionsForPerson(it, activeEngineId) != null } ?: true
        mutableStateOf(!hasCached)
    }

    var renamingPerson by remember { mutableStateOf<PersonSummary?>(null) }
    var mergingPerson by remember { mutableStateOf<PersonSummary?>(null) }
    var editingFace by remember { mutableStateOf<StoredFace?>(null) }
    var editingRelationsFor by remember { mutableStateOf<PersonSummary?>(null) }
    var editingFactsFor by remember { mutableStateOf<PersonSummary?>(null) }
    var bulkAssignFaces by remember { mutableStateOf<Pair<String, List<Pair<String, Int>>>?>(null) }

    val voiceController = rememberVoiceInputController(
        onPartialResult = { searchQuery = it },
        onFinalResult = { searchQuery = it },
        onError = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
    )

    val mutationWriteMutex = remember { Mutex() }

    fun optimisticallyMergePeople(sourceIds: Collection<String>, targetId: String) {
        val sourceSet = sourceIds.toHashSet()
        if (sourceSet.isEmpty()) return
        val removedFromVisible = visiblePeople.filter { it.id in sourceSet }
        val removedFromHidden = hiddenPeople.filter { it.id in sourceSet }
        val addedFaces = removedFromVisible.sumOf { it.faceCount } + removedFromHidden.sumOf { it.faceCount }
        val addedClusters = removedFromVisible.sumOf { it.clusterCount } + removedFromHidden.sumOf { it.clusterCount }
        val anySourceMe = removedFromVisible.any { it.isMe } || removedFromHidden.any { it.isMe }
        visiblePeople = visiblePeople
            .filterNot { it.id in sourceSet }
            .map { p ->
                if (p.id == targetId) {
                    p.copy(
                        faceCount = p.faceCount + addedFaces,
                        clusterCount = p.clusterCount + addedClusters,
                        isMe = p.isMe || anySourceMe
                    )
                } else p
            }
        hiddenPeople = hiddenPeople
            .filterNot { it.id in sourceSet }
            .map { p ->
                if (p.id == targetId) {
                    p.copy(
                        faceCount = p.faceCount + addedFaces,
                        clusterCount = p.clusterCount + addedClusters,
                        isMe = p.isMe || anySourceMe
                    )
                } else p
            }
        mergeSuggestions = mergeSuggestions.filterNot {
            it.source.id in sourceSet || it.target.id in sourceSet
        }
    }

    fun optimisticallyRenamePerson(personId: String, newName: String) {
        val trimmed = newName.trim()
        visiblePeople = visiblePeople.map { p ->
            if (p.id == personId) p.copy(displayName = trimmed) else p
        }
        hiddenPeople = hiddenPeople.map { p ->
            if (p.id == personId) p.copy(displayName = trimmed) else p
        }
        mergeSuggestions = mergeSuggestions.map { s ->
            when {
                s.source.id == personId -> s.copy(source = s.source.copy(displayName = trimmed))
                s.target.id == personId -> s.copy(target = s.target.copy(displayName = trimmed))
                else -> s
            }
        }
        personReviewSuggestions = personReviewSuggestions.map { r ->
            if (r.sourcePersonId == personId) r.copy(sourcePersonName = trimmed) else r
        }
    }

    fun optimisticallyRemoveFaces(
        sourcePersonId: String,
        facePairs: Collection<Pair<String, Int>>,
        targetPersonId: String? = null
    ) {
        if (facePairs.isEmpty()) return
        val pairSet = facePairs.toHashSet()
        val removedCount = pairSet.size
        if (selectedPersonId == sourcePersonId) {
            val remainingFaces = personFaces.filterNot { (it.mediaUri to it.faceIndex) in pairSet }
            personFaces = remainingFaces
            personMediaUris = remainingFaces.mapTo(LinkedHashSet()) { it.mediaUri }
        }
        fun adjustList(list: List<PersonSummary>): List<PersonSummary> = list.mapNotNull { p ->
            when (p.id) {
                sourcePersonId -> {
                    val nextCount = (p.faceCount - removedCount).coerceAtLeast(0)
                    if (nextCount <= 0) null else p.copy(faceCount = nextCount)
                }
                targetPersonId -> p.copy(faceCount = p.faceCount + removedCount)
                else -> p
            }
        }
        visiblePeople = adjustList(visiblePeople)
        hiddenPeople = adjustList(hiddenPeople)
    }

    fun showMutationSnackbar(
        message: String,
        undoable: Boolean = false,
        mutation: suspend () -> Unit
    ) {
        scope.launch {
            var correctionId: Long? = null
            val succeeded = mutationWriteMutex.withLock {
                val previousCorrectionId = if (undoable) {
                    withContext(Dispatchers.IO) { store.latestCorrectionId(activeEngineId) }
                } else {
                    null
                }
                try {
                    mutation()
                    if (undoable) {
                        correctionId = withContext(Dispatchers.IO) { store.latestCorrectionId(activeEngineId) }
                            ?.takeIf { it != previousCorrectionId }
                    }
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
            }

            snackbarHostState.currentSnackbarData?.dismiss()
            if (!succeeded) {
                snackbarHostState.showSnackbar(
                    "Couldn't complete action",
                    duration = SnackbarDuration.Short
                )
                return@launch
            }

            val result = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = if (correctionId != null) "Undo" else null,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed && correctionId != null) {
                val undone = mutationWriteMutex.withLock {
                    withContext(Dispatchers.IO) {
                        store.undoCorrection(correctionId!!, activeEngineId)
                    }
                }
                if (undone != null) {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(undone, duration = SnackbarDuration.Short)
                }
            }
        }
    }

    LaunchedEffect(storeVersion, restoreVersion, isVisible, activeEngineId) {
        if (!isVisible) return@LaunchedEffect
        // Stage 1: render visible people immediately (0ms from RAM cache or 1-row SQLite snapshot)
        val vis = if (store.isVisiblePeopleCacheFresh(activeEngineId)) {
            store.getCachedVisiblePeople(activeEngineId)
        } else {
            null
        } ?: withContext(Dispatchers.IO) {
            runCatching { store.loadVisiblePeopleCached(activeEngineId) }.getOrDefault(emptyList())
        }
        if (visiblePeople != vis) {
            visiblePeople = vis
        }
        // Stage 2: lightweight hidden people + recent corrections (fast indexed queries)
        val (hid, history) = withContext(Dispatchers.IO) {
            val h = runCatching { store.loadHiddenPeople(activeEngineId) }.getOrDefault(emptyList())
            val rec = runCatching { store.getRecentCorrections(activeEngineId, limit = 25) }.getOrDefault(emptyList())
            h to rec
        }
        hiddenPeople = hid
        recentCorrections = history
    }

    // Cooperatively warm visible people avatars in the background (uncapped, scroll-idle-aware, cancellable)
    LaunchedEffect(visiblePeople, activeEngineId, isVisible) {
        if (!isVisible || visiblePeople.isEmpty()) return@LaunchedEffect
        delay(250L)
        com.amresalehin.emre.people.data.FaceThumbnailFetcher.prewarmPeopleAvatarsAsync(
            context = context,
            people = visiblePeople,
            fallbackEngineId = activeEngineId
        )
    }

    // Immediately warm persisted merge + review suggestions from SQLite into memory on open,
    // and silently precompute any missing merge or per-person review suggestions in the background.
    LaunchedEffect(isVisible, activeEngineId, restoreVersion, visiblePeople.size >= 2) {
        if (!isVisible || visiblePeople.isEmpty()) return@LaunchedEffect
        val (mergeReady, reviewReady) = withContext(Dispatchers.IO) {
            runCatching { store.warmPersistedSuggestionsIntoMemory(activeEngineId) }
            val mReady = if (visiblePeople.size >= 2) {
                runCatching { store.hasPersistedMergeSuggestions(activeEngineId) }.getOrDefault(false)
            } else {
                true
            }
            val rReady = runCatching { store.hasPersistedReviewSuggestions(activeEngineId) }.getOrDefault(false)
            mReady to rReady
        }
        store.getCachedMergeSuggestions(activeEngineId)?.let { warmed ->
            mergeSuggestions = warmed
            isLoadingMergeSuggestions = false
        }
        selectedPersonId?.let { pid ->
            store.getCachedReviewSuggestionsForPerson(pid, activeEngineId)?.let { warmed ->
                personReviewSuggestions = warmed
                isLoadingPersonReviewSuggestions = false
            }
        }
        if (!mergeReady || !reviewReady) {
            withContext(Dispatchers.Default) {
                runCatching { store.precomputeAllSuggestions(activeEngineId) }
            }
            store.getCachedMergeSuggestions(activeEngineId)?.let { warmed ->
                mergeSuggestions = warmed
                isLoadingMergeSuggestions = false
            }
            selectedPersonId?.let { pid ->
                store.getCachedReviewSuggestionsForPerson(pid, activeEngineId)?.let { warmed ->
                    personReviewSuggestions = warmed
                    isLoadingPersonReviewSuggestions = false
                }
            }
        }
    }

    // Serve precomputed merge suggestions instantly when the user opens the Merge tab (never wiping on transient errors)
    LaunchedEffect(storeVersion, restoreVersion, isVisible, activeEngineId, activeTab) {
        if (!isVisible || activeTab != PeopleTab.MERGE) return@LaunchedEffect
        val cached = store.getCachedMergeSuggestions(activeEngineId)
        if (cached != null) {
            mergeSuggestions = cached
            isLoadingMergeSuggestions = false
            return@LaunchedEffect
        }
        isLoadingMergeSuggestions = true
        try {
            val loaded = withContext(Dispatchers.IO) {
                store.findMergeSuggestions(activeEngineId)
            }
            mergeSuggestions = loaded
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Preserve previously loaded suggestions on transient read errors
        } finally {
            isLoadingMergeSuggestions = false
        }
    }

    // Load per-person review suggestions for the active person detail screen (drives Review tab + badge)
    LaunchedEffect(selectedPersonId, storeVersion, restoreVersion, isVisible, activeEngineId) {
        val pid = selectedPersonId
        if (!isVisible || pid == null) {
            if (pid == null) {
                personReviewSuggestions = emptyList()
                isLoadingPersonReviewSuggestions = false
            }
            return@LaunchedEffect
        }
        val cached = store.getCachedReviewSuggestionsForPerson(pid, activeEngineId)
        if (cached != null) {
            personReviewSuggestions = cached
            isLoadingPersonReviewSuggestions = false
            return@LaunchedEffect
        }
        isLoadingPersonReviewSuggestions = true
        try {
            val loaded = withContext(Dispatchers.IO) {
                store.findReviewSuggestionsForPerson(pid, activeEngineId)
            }
            if (selectedPersonId == pid) {
                personReviewSuggestions = loaded
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Preserve previous review suggestions on transient read errors
        } finally {
            if (selectedPersonId == pid) {
                isLoadingPersonReviewSuggestions = false
            }
        }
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
            coAppearancesLoadedFor = null
            soloMediaUris = emptySet()
            groupMediaUris = emptySet()
        } else {
            // Stage 1: only query faces if not already served synchronously from cache
            val cachedFaces = store.getCachedFacesForPerson(pid)
            if (cachedFaces == null) {
                val (faces, uris) = withContext(Dispatchers.IO) {
                    val loaded = runCatching { store.facesForPerson(pid) }.getOrDefault(emptyList())
                    val uriSet = if (loaded.isNotEmpty()) loaded.mapTo(LinkedHashSet()) { it.mediaUri }
                        else runCatching { store.mediaUrisForPerson(pid) }.getOrDefault(emptySet())
                    loaded to uriSet
                }
                personFaces = faces
                personMediaUris = uris
            }
            // Stage 2: lightweight relations/facts + deferred solo/group split (never blocks first frame)
            val (rels, facts) = withContext(Dispatchers.IO) {
                val r = runCatching { store.relationsForPerson(pid) }.getOrDefault(emptyList())
                val f = runCatching { store.factsForPerson(pid) }.getOrDefault(emptyList())
                r to f
            }
            personRelations = rels
            personFacts = facts
            delay(180L)
            val (solos, groups) = withContext(Dispatchers.IO) {
                runCatching { store.splitSoloAndGroupMediaUris(pid) }.getOrDefault(emptySet<String>() to emptySet())
            }
            soloMediaUris = solos
            groupMediaUris = groups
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
        editingRelationsFor != null || editingFactsFor != null || bulkAssignFaces != null

    BackHandler(enabled = interceptBack) {
        when {
            renamingPerson != null -> renamingPerson = null
            mergingPerson != null -> mergingPerson = null
            editingFace != null -> editingFace = null
            editingRelationsFor != null -> editingRelationsFor = null
            editingFactsFor != null -> editingFactsFor = null
            bulkAssignFaces != null -> bulkAssignFaces = null
            selectedPersonId != null && selectedPersonId != initialPersonId -> selectedPersonId = null
            searchQuery.isNotBlank() -> searchQuery = ""
            activeTab != PeopleTab.HOME -> activeTab = PeopleTab.HOME
            else -> onBack()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            GalleryFloatingSnackbarHost(
                hostState = snackbarHostState
            )
        },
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
                    reviewSuggestions = personReviewSuggestions,
                    isLoadingReviewSuggestions = isLoadingPersonReviewSuggestions,
                    hasUndoHistory = hasUndoHistory,
                    photoByUri = photoByUri,
                    gridColumns = gridColumns.coerceIn(2, 5),
                    gridStyle = gridStyle,
                    allPeople = allPeople,
                    onLoadCoAppearances = {
                        val pid = selectedPerson.id
                        if (coAppearancesLoadedFor != pid) {
                            coAppearancesLoadedFor = pid
                            scope.launch {
                                val loaded = withContext(Dispatchers.IO) {
                                    runCatching { store.coAppearancesForPerson(pid, limit = 16) }.getOrDefault(emptyList())
                                }
                                if (selectedPersonId == pid) {
                                    personCoAppearances = loaded
                                }
                            }
                        }
                    },
                    loadSharedUris = { otherIds, exactOnly ->
                        withContext(Dispatchers.IO) {
                            if (otherIds.isEmpty()) return@withContext emptySet()
                            if (exactOnly) {
                                store.exactSharedMediaUris(listOf(selectedPerson.id) + otherIds, activeEngineId)
                            } else {
                                var intersection: Set<String>? = null
                                for (oid in otherIds) {
                                    val shared = store.sharedMediaUris(selectedPerson.id, oid)
                                    intersection = if (intersection == null) shared else intersection.intersect(shared)
                                    if (intersection.isEmpty()) break
                                }
                                intersection.orEmpty()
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
                    onTogglePin = {
                        scope.launch(Dispatchers.IO) {
                            store.setPersonPinned(selectedPerson.id, !selectedPerson.isPinned)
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
                        optimisticallyRemoveFaces(selectedPerson.id, listOf(face.mediaUri to face.faceIndex))
                        showMutationSnackbar("Removed face from person", undoable = true) {
                            withContext(Dispatchers.IO) {
                                store.removeFaceFromPerson(face.mediaUri, face.faceIndex, activeEngineId)
                            }
                        }
                    },
                    onBulkRemoveFaces = { facePairs ->
                        optimisticallyRemoveFaces(selectedPerson.id, facePairs)
                        showMutationSnackbar("Removed ${facePairs.size} face(s)") {
                            withContext(Dispatchers.IO) {
                                store.dismissFaces(facePairs, activeEngineId)
                            }
                        }
                    },
                    onBulkMoveFaces = { facePairs ->
                        bulkAssignFaces = selectedPerson.id to facePairs
                    },
                    onBulkSplitFaces = { facePairs ->
                        optimisticallyRemoveFaces(selectedPerson.id, facePairs)
                        showMutationSnackbar("Split ${facePairs.size} face(s) into new person") {
                            withContext(Dispatchers.IO) {
                                store.splitFacesIntoNewPerson(facePairs, "", activeEngineId)
                            }
                        }
                    },
                    onConfirmReviewSuggestion = { suggestion ->
                        val targetName = selectedPerson.displayName.ifBlank {
                            if (selectedPerson.isMe) "Me" else "person"
                        }
                        personReviewSuggestions = personReviewSuggestions.filterNot {
                            it.face.mediaUri == suggestion.face.mediaUri && it.face.faceIndex == suggestion.face.faceIndex
                        }
                        showMutationSnackbar("Added face to $targetName", undoable = true) {
                            withContext(Dispatchers.IO) {
                                store.confirmReviewSuggestion(
                                    personId = selectedPerson.id,
                                    mediaUri = suggestion.face.mediaUri,
                                    faceIndex = suggestion.face.faceIndex,
                                    engineId = activeEngineId
                                )
                            }
                        }
                    },
                    onDismissReviewSuggestion = { suggestion ->
                        personReviewSuggestions = personReviewSuggestions.filterNot {
                            it.face.mediaUri == suggestion.face.mediaUri && it.face.faceIndex == suggestion.face.faceIndex
                        }
                        scope.launch(Dispatchers.IO) {
                            store.dismissReviewSuggestion(
                                personId = selectedPerson.id,
                                mediaUri = suggestion.face.mediaUri,
                                faceIndex = suggestion.face.faceIndex,
                                engineId = activeEngineId
                            )
                        }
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
                    mergeSuggestions = mergeSuggestions,
                    isLoadingMergeSuggestions = isLoadingMergeSuggestions,
                    recentCorrections = recentCorrections,
                    onUndoCorrection = { entry ->
                        scope.launch {
                            val undone = withContext(Dispatchers.IO) { store.undoCorrection(entry.id, activeEngineId) }
                            if (undone != null) snackbarHostState.showSnackbar(undone)
                        }
                    },
                    onAcceptMerge = { suggestion ->
                        optimisticallyMergePeople(listOf(suggestion.source.id), suggestion.target.id)
                        showMutationSnackbar("Merged similar people", undoable = true) {
                            withContext(Dispatchers.IO) {
                                store.mergePeople(suggestion.source.id, suggestion.target.id)
                            }
                        }
                    },
                    onDismissSuggestion = { suggestion ->
                        mergeSuggestions = mergeSuggestions.filterNot {
                            (it.source.id == suggestion.source.id && it.target.id == suggestion.target.id) ||
                                (it.source.id == suggestion.target.id && it.target.id == suggestion.source.id)
                        }
                        scope.launch(Dispatchers.IO) {
                            store.dismissMergeSuggestion(suggestion.source.id, suggestion.target.id, activeEngineId)
                        }
                    },
                    onBack = onBack,
                    onOpenIndexStatus = onOpenIndexStatus,
                    onOpenPerson = { selectedPersonId = it.id },
                    onBulkPinPeople = { ids, pinned ->
                        showMutationSnackbar(if (pinned) "Pinned ${ids.size}" else "Unpinned ${ids.size}") {
                            withContext(Dispatchers.IO) {
                                store.setPeoplePinnedBatch(ids, pinned)
                            }
                        }
                    },
                    onBulkHidePeople = { ids, hidden ->
                        showMutationSnackbar(if (hidden) "Hidden ${ids.size}" else "Unhidden ${ids.size}") {
                            withContext(Dispatchers.IO) {
                                store.setPeopleHiddenBatch(ids, hidden)
                            }
                        }
                    },
                    onBulkMergePeople = { selectedList ->
                        if (selectedList.size == 1) {
                            mergingPerson = selectedList.first()
                        } else if (selectedList.size >= 2) {
                            val sorted = selectedList.sortedWith(
                                compareByDescending<PersonSummary> { it.isMe }
                                    .thenByDescending { it.isNamed }
                                    .thenByDescending { it.faceCount }
                            )
                            val target = sorted.first()
                            val sources = sorted.drop(1)
                            val sourceIds = sources.map { it.id }
                            optimisticallyMergePeople(sourceIds, target.id)
                            showMutationSnackbar("Merged ${selectedList.size} people") {
                                withContext(Dispatchers.IO) {
                                    store.mergePeopleBatch(sourceIds, target.id)
                                }
                            }
                        }
                    }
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
                optimisticallyRenamePerson(target.id, newName)
                showMutationSnackbar("Updated name", undoable = true) {
                    withContext(Dispatchers.IO) { store.renamePerson(target.id, newName) }
                }
            }
        )
    }

    bulkAssignFaces?.let { (sourcePersonId, facePairs) ->
        AssignFacesSheet(
            faceCount = facePairs.size,
            allPeople = allPeople,
            excludePersonId = sourcePersonId,
            onDismiss = { bulkAssignFaces = null },
            onAssignToExisting = { target ->
                bulkAssignFaces = null
                optimisticallyRemoveFaces(sourcePersonId, facePairs, targetPersonId = target.id)
                showMutationSnackbar("Moved ${facePairs.size} face(s)") {
                    withContext(Dispatchers.IO) {
                        store.assignFacesToPerson(facePairs, target.id, activeEngineId)
                    }
                }
            },
            onCreateNewPerson = { name ->
                bulkAssignFaces = null
                optimisticallyRemoveFaces(sourcePersonId, facePairs)
                showMutationSnackbar("Moved ${facePairs.size} face(s) to $name") {
                    withContext(Dispatchers.IO) {
                        store.splitFacesIntoNewPerson(facePairs, name, activeEngineId)
                    }
                }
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
                optimisticallyMergePeople(listOf(source.id), target.id)
                selectedPersonId = target.id
                showMutationSnackbar("Merged people", undoable = true) {
                    withContext(Dispatchers.IO) { store.mergePeople(source.id, target.id) }
                }
            },
            onCreateNewPerson = { name ->
                mergingPerson = null
                optimisticallyRenamePerson(source.id, name)
                showMutationSnackbar("Updated name", undoable = true) {
                    withContext(Dispatchers.IO) { store.renamePerson(source.id, name) }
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
    mergeSuggestions: List<MergeSuggestion>,
    isLoadingMergeSuggestions: Boolean,
    recentCorrections: List<CorrectionEntry>,
    onUndoCorrection: (CorrectionEntry) -> Unit,
    onAcceptMerge: (MergeSuggestion) -> Unit,
    onDismissSuggestion: (MergeSuggestion) -> Unit,
    onBack: () -> Unit,
    onOpenIndexStatus: () -> Unit,
    onOpenPerson: (PersonSummary) -> Unit,
    onBulkPinPeople: (Set<String>, Boolean) -> Unit,
    onBulkHidePeople: (Set<String>, Boolean) -> Unit,
    onBulkMergePeople: (List<PersonSummary>) -> Unit
) {
    val gridState = rememberLazyGridState()
    val mergeListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showGridBackToTop by remember { derivedStateOf { gridState.firstVisibleItemIndex > 4 } }
    val showMergeBackToTop by remember { derivedStateOf { mergeListState.firstVisibleItemIndex > 2 } }
    val showHistoryBackToTop by remember { derivedStateOf { historyListState.firstVisibleItemIndex > 2 } }

    var selectedCategory by remember { mutableStateOf("all") }
    var sortMode by remember { mutableStateOf(PeopleSortMode.COUNT) }
    var peopleGridColumns by remember { mutableIntStateOf(3) }
    var showViewOptionsSheet by remember { mutableStateOf(false) }
    var selectedPersonIds by remember(activeTab) { mutableStateOf<Set<String>>(emptySet()) }
    val isListOnlyTab = activeTab == PeopleTab.HISTORY || activeTab == PeopleTab.MERGE
    val inSelectionMode = selectedPersonIds.isNotEmpty() && !isListOnlyTab
    val hasPets = remember(people) { people.any { it.isPet } }
    val filtered = remember(people, searchQuery, extraMatchedIds, selectedCategory, activeTab, sortMode) {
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
        val matched = if (q.isEmpty()) byCat
        else byCat.filter {
            it.displayName.contains(q, ignoreCase = true) ||
                it.id in extraMatchedIds ||
                (it.isMe && q.equals("me", ignoreCase = true)) ||
                (it.isPet && (q.equals("pet", ignoreCase = true) || q.equals("pets", ignoreCase = true) ||
                    (it.petSpecies.isNotBlank() && it.petSpecies.contains(q, ignoreCase = true))))
        }
        when (sortMode) {
            PeopleSortMode.COUNT -> matched.sortedWith(
                compareByDescending<PersonSummary> { it.isPinned }
                    .thenByDescending { it.isMe }
                    .thenByDescending { it.faceCount }
                    .thenBy { it.displayName.lowercase(Locale.getDefault()) }
            )
            PeopleSortMode.NAME -> matched.sortedWith(
                compareByDescending<PersonSummary> { it.isPinned }
                    .thenByDescending { it.isMe }
                    .thenByDescending { it.isNamed }
                    .thenBy { it.displayName.lowercase(Locale.getDefault()) }
            )
            PeopleSortMode.RECENT -> matched.sortedWith(
                compareByDescending<PersonSummary> { it.isPinned }
                    .thenByDescending { it.isMe }
                    .thenByDescending { it.updatedAt }
                    .thenByDescending { it.faceCount }
            )
        }
    }
    val visibleFilteredIds = remember(filtered) { filtered.mapTo(LinkedHashSet()) { it.id } }
    LaunchedEffect(visibleFilteredIds) {
        if (selectedPersonIds.isNotEmpty()) {
            val pruned = selectedPersonIds.intersect(visibleFilteredIds)
            if (pruned != selectedPersonIds) selectedPersonIds = pruned
        }
    }
    BackHandler(enabled = inSelectionMode) {
        selectedPersonIds = emptySet()
    }
    val peopleSlideController = remember { PeopleIdSlideSelectionController() }
    SideEffect {
        peopleSlideController.updateState(
            orderedIds = filtered.map { it.id },
            selectedIds = selectedPersonIds,
            onSelectionChange = { selectedPersonIds = it }
        )
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomClearance = PEOPLE_FLOATING_BAR_CLEARANCE + navBarBottom

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (inSelectionMode) {
                val allSelected = visibleFilteredIds.isNotEmpty() && visibleFilteredIds.all { it in selectedPersonIds }
                PeopleFloatingSelectionTopBar(
                    selectedCount = selectedPersonIds.size,
                    allSelected = allSelected,
                    onClose = { selectedPersonIds = emptySet() },
                    onToggleSelectAll = {
                        selectedPersonIds = if (allSelected) emptySet() else visibleFilteredIds
                    }
                )
            } else PeopleFloatingTopBarContainer(testTag = "people_floating_top_bar") {
                IconButton(
                    onClick = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        if (searchQuery.isNotEmpty() && !isListOnlyTab) {
                            onSearchQueryChange("")
                        } else {
                            onBack()
                        }
                    },
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (isListOnlyTab) {
                    Text(
                        text = if (activeTab == PeopleTab.MERGE) "Merge" else "History",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp).basicMarquee(iterations = Int.MAX_VALUE)
                    )
                } else {
                    val focusInputAndShowKeyboard: () -> Unit = {
                        try { searchFocusRequester.requestFocus() } catch (_: Exception) {}
                        keyboardController?.show()
                    }
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = focusInputAndShowKeyboard
                            ),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        val placeholder = if (activeTab == PeopleTab.HIDDEN) "Search hidden…" else "Search people…"
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocusRequester)
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Clear search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = onToggleVoice,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = EmreMicIcon,
                            contentDescription = "Voice search",
                            tint = if (isVoiceListening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = { showViewOptionsSheet = true },
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("people_view_options_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "View options",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            if (activeTab == PeopleTab.MERGE) {
                if (mergeSuggestions.isEmpty() && isLoadingMergeSuggestions) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = bottomClearance),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (mergeSuggestions.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = bottomClearance),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CompareArrows,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(38.dp)
                            )
                            Text(
                                text = "No merge suggestions",
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    val safeMergeSuggestions = remember(mergeSuggestions) {
                        mergeSuggestions.distinctBy { "${it.target.id}_${it.source.id}" }
                    }
                    var selectedMergeKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
                    val isMergeSelectionMode = selectedMergeKeys.isNotEmpty()
                    BackHandler(enabled = isMergeSelectionMode) { selectedMergeKeys = emptySet() }

                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            state = mergeListState,
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = if (isMergeSelectionMode) 68.dp else 4.dp,
                                bottom = bottomClearance + 16.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(
                                safeMergeSuggestions,
                                key = { "${it.target.id}_${it.source.id}" }
                            ) { s ->
                                val mergeKey = "${s.target.id}_${s.source.id}"
                                val isMergeSelected = mergeKey in selectedMergeKeys
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isMergeSelected) {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    border = if (isMergeSelected) {
                                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface)
                                    } else null,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .combinedClickable(
                                            onClick = {
                                                if (isMergeSelectionMode) {
                                                    selectedMergeKeys = if (isMergeSelected) {
                                                        selectedMergeKeys - mergeKey
                                                    } else {
                                                        selectedMergeKeys + mergeKey
                                                    }
                                                }
                                            },
                                            onLongClick = {
                                                selectedMergeKeys = if (isMergeSelected) {
                                                    selectedMergeKeys - mergeKey
                                                } else {
                                                    selectedMergeKeys + mergeKey
                                                }
                                            }
                                        )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable { onOpenPerson(s.target) }
                                                    .padding(4.dp)
                                            ) {
                                                SuggestionAvatar(s.target)
                                            }
                                            Icon(
                                                imageVector = Icons.Outlined.CompareArrows,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable { onOpenPerson(s.source) }
                                                    .padding(4.dp)
                                            ) {
                                                SuggestionAvatar(s.source)
                                            }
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
                        if (isMergeSelectionMode) {
                            CollectionSelectionTopBar(
                                selectedCount = selectedMergeKeys.size,
                                allSelected = safeMergeSuggestions.isNotEmpty() && selectedMergeKeys.size == safeMergeSuggestions.size,
                                onClose = { selectedMergeKeys = emptySet() },
                                onToggleSelectAll = {
                                    selectedMergeKeys = if (selectedMergeKeys.size == safeMergeSuggestions.size) {
                                        emptySet()
                                    } else {
                                        safeMergeSuggestions.map { "${it.target.id}_${it.source.id}" }.toSet()
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                            CollectionSelectionActionBar(
                                actions = listOf(
                                    CatalogueSelectionAction(
                                        label = "Merge",
                                        icon = Icons.Outlined.CompareArrows,
                                        onClick = {
                                            val targets = safeMergeSuggestions.filter { "${it.target.id}_${it.source.id}" in selectedMergeKeys }
                                            selectedMergeKeys = emptySet()
                                            targets.forEach(onAcceptMerge)
                                        }
                                    ),
                                    CatalogueSelectionAction(
                                        label = "Different",
                                        icon = Icons.Outlined.Close,
                                        onClick = {
                                            val targets = safeMergeSuggestions.filter { "${it.target.id}_${it.source.id}" in selectedMergeKeys }
                                            selectedMergeKeys = emptySet()
                                            targets.forEach(onDismissSuggestion)
                                        }
                                    )
                                ),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                                    .padding(bottom = bottomClearance)
                            )
                        }
                        HomeFastScrollbar(
                            listState = mergeListState,
                            topContentPadding = 4.dp,
                            bottomContentPadding = bottomClearance + 16.dp,
                            thumbColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (activeTab == PeopleTab.HISTORY) {
                if (recentCorrections.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = bottomClearance),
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
                            bottom = bottomClearance + 16.dp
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
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    if (entry.secondaryPreviewMediaUri != null && entry.secondaryPreviewFaceIndex != null) {
                                        Box(
                                            modifier = Modifier
                                                .width(56.dp)
                                                .height(40.dp),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            PeopleFaceThumbnail(
                                                mediaUri = entry.previewMediaUri,
                                                faceIndex = entry.previewFaceIndex,
                                                engineId = entry.engineId,
                                                bounds = entry.previewBounds,
                                                fallbackText = entry.description,
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(CircleShape)
                                            )
                                            PeopleFaceThumbnail(
                                                mediaUri = entry.secondaryPreviewMediaUri,
                                                faceIndex = entry.secondaryPreviewFaceIndex,
                                                engineId = entry.engineId,
                                                bounds = entry.secondaryPreviewBounds,
                                                fallbackText = entry.description,
                                                modifier = Modifier
                                                    .offset(x = 20.dp)
                                                    .size(34.dp)
                                                    .clip(CircleShape)
                                                    .border(
                                                        width = 1.5.dp,
                                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                        shape = CircleShape
                                                    )
                                            )
                                        }
                                    } else {
                                        PeopleFaceThumbnail(
                                            mediaUri = entry.previewMediaUri,
                                            faceIndex = entry.previewFaceIndex,
                                            engineId = entry.engineId,
                                            bounds = entry.previewBounds,
                                            fallbackText = entry.description,
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                        )
                                    }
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
                                    PeopleMinimalPill(
                                        label = "Undo",
                                        selected = isLatest,
                                        onClick = { onUndoCorrection(entry) }
                                    )
                                }
                            }
                        }
                    }
                    HomeFastScrollbar(
                        listState = historyListState,
                        topContentPadding = 4.dp,
                        bottomContentPadding = bottomClearance + 16.dp,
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
                val appCtx = LocalContext.current.applicationContext
                LaunchedEffect(filtered, gridState) {
                    if (filtered.isEmpty()) return@LaunchedEffect
                    snapshotFlow {
                        gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    }
                        .distinctUntilChanged()
                        .collectLatest { lastVisible ->
                            val start = (lastVisible + 1).coerceAtLeast(0)
                            if (start < filtered.size) {
                                com.amresalehin.emre.people.data.FaceThumbnailFetcher.prewarmPeopleAvatarsAsync(
                                    context = appCtx,
                                    people = filtered.subList(start, filtered.size)
                                )
                            }
                        }
                }
                Box(modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    flingBehavior = rememberGalleryFlingBehavior(),
                    state = gridState,
                    columns = GridCells.Fixed(peopleGridColumns),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = bottomClearance + 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .then(rememberPeopleGridSlideSelectionGestureModifier(peopleSlideController, gridState))
                ) {
                    items(filtered, key = { it.id }) { person ->
                        val isSelected = person.id in selectedPersonIds
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(rememberPeopleGridSlideSelectionTargetModifier(person.id, peopleSlideController))
                                .clickable {
                                    if (inSelectionMode) {
                                        selectedPersonIds = if (isSelected) selectedPersonIds - person.id else selectedPersonIds + person.id
                                    } else {
                                        onOpenPerson(person)
                                    }
                                }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                            ) {
                                PeopleFaceThumbnail(
                                    mediaUri = person.portraitUri,
                                    faceIndex = person.portraitFaceIndex,
                                    engineId = person.engineId,
                                    bounds = person.portraitBounds,
                                    fallbackText = person.displayName,
                                    contentDescription = person.displayName.ifBlank { "Person" },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .then(
                                            if (isSelected) {
                                                Modifier.border(2.5.dp, MaterialTheme.colorScheme.inverseSurface, CircleShape)
                                            } else {
                                                Modifier
                                            }
                                        )
                                )
                                if (isSelected) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.inverseSurface,
                                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(22.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Outlined.Check,
                                                contentDescription = "Selected",
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                } else if (inSelectionMode) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.28f),
                                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(22.dp)
                                    ) {}
                                } else if (person.isPinned) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(20.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Outlined.Star,
                                                contentDescription = "Pinned",
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                    }
                                }
                            }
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
                                softWrap = false,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
            visible = when (activeTab) {
                PeopleTab.HISTORY -> showHistoryBackToTop
                PeopleTab.MERGE -> showMergeBackToTop
                else -> showGridBackToTop
            },
            onClick = {
                scope.launch {
                    when (activeTab) {
                        PeopleTab.HISTORY -> historyListState.scrollToItem(0)
                        PeopleTab.MERGE -> mergeListState.scrollToItem(0)
                        else -> gridState.scrollToItem(0)
                    }
                }
            },
            bottomPadding = bottomClearance + 8.dp
        )

        if (inSelectionMode) {
            val selectedPeople = remember(filtered, selectedPersonIds) {
                filtered.filter { it.id in selectedPersonIds }
            }
            val allPinned = selectedPeople.isNotEmpty() && selectedPeople.all { it.isPinned }
            val isHiddenTab = activeTab == PeopleTab.HIDDEN
            PeopleFloatingSelectionActionBar(
                actions = listOf(
                    PeopleSelectionAction(
                        label = if (allPinned) "Unpin" else "Pin",
                        icon = Icons.Outlined.Star,
                        testTag = "people_selection_pin",
                        onClick = {
                            val targets = selectedPersonIds
                            selectedPersonIds = emptySet()
                            onBulkPinPeople(targets, !allPinned)
                        }
                    ),
                    PeopleSelectionAction(
                        label = "Merge",
                        icon = Icons.Outlined.CompareArrows,
                        testTag = "people_selection_merge",
                        onClick = {
                            val targets = selectedPeople
                            selectedPersonIds = emptySet()
                            onBulkMergePeople(targets)
                        }
                    ),
                    PeopleSelectionAction(
                        label = if (isHiddenTab) "Unhide" else "Hide",
                        icon = if (isHiddenTab) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                        testTag = "people_selection_hide",
                        onClick = {
                            val targets = selectedPersonIds
                            selectedPersonIds = emptySet()
                            onBulkHidePeople(targets, !isHiddenTab)
                        }
                    )
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        } else {
            PeopleFloatingNavigationBar(
                current = activeTab,
                hiddenBadgeCount = hiddenCount,
                mergeBadgeCount = 0,
                onSelect = onSelectTab,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }

    if (showViewOptionsSheet) {
        PeopleViewOptionsBottomSheet(
            gridColumns = peopleGridColumns,
            sortMode = sortMode,
            selectedCategory = selectedCategory,
            hasPets = hasPets,
            onGridColumnsChange = { peopleGridColumns = it },
            onSortModeChange = { sortMode = it },
            onCategoryChange = { selectedCategory = it },
            onOpenIndexStatus = {
                showViewOptionsSheet = false
                onOpenIndexStatus()
            },
            onDismiss = { showViewOptionsSheet = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    reviewSuggestions: List<PersonReviewSuggestion>,
    isLoadingReviewSuggestions: Boolean,
    hasUndoHistory: Boolean,
    photoByUri: Map<String, MediaItem>,
    gridColumns: Int,
    gridStyle: String,
    allPeople: List<PersonSummary>,
    onLoadCoAppearances: () -> Unit,
    loadSharedUris: suspend (List<String>, Boolean) -> Set<String>,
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
    onTogglePin: () -> Unit,
    onToggleHidden: () -> Unit,
    onSetCover: (StoredFace) -> Unit,
    onRemoveFace: (StoredFace) -> Unit,
    onBulkRemoveFaces: (List<Pair<String, Int>>) -> Unit,
    onBulkMoveFaces: (List<Pair<String, Int>>) -> Unit,
    onBulkSplitFaces: (List<Pair<String, Int>>) -> Unit,
    onConfirmReviewSuggestion: (PersonReviewSuggestion) -> Unit,
    onDismissReviewSuggestion: (PersonReviewSuggestion) -> Unit
) {
    val gridState = rememberLazyGridState()
    val rowListState = rememberLazyListState()
    val reviewListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }
    var showDetailViewOptions by remember { mutableStateOf(false) }
    var detailGridColumns by remember(person.id, gridColumns) { mutableIntStateOf(gridColumns.coerceIn(1, 6)) }
    var detailGridStyle by remember(person.id, gridStyle) { mutableStateOf(normalizeHomeGridStyle(gridStyle)) }
    var detailListView by remember(person.id) { mutableStateOf(false) }
    var detailSortOrder by remember(person.id) { mutableStateOf("date_taken_desc") }
    var detailGroupBy by remember(person.id) { mutableStateOf("month") }
    val randomSeed by RandomSortOrder.seed.collectAsStateWithLifecycle()
    var actionFace by remember { mutableStateOf<StoredFace?>(null) }
    var detailTab by remember(person.id) { mutableStateOf(PersonDetailTab.PHOTOS) }
    LaunchedEffect(reviewSuggestions.isEmpty(), isLoadingReviewSuggestions, detailTab) {
        if (detailTab == PersonDetailTab.REVIEW && reviewSuggestions.isEmpty() && !isLoadingReviewSuggestions) {
            detailTab = PersonDetailTab.PHOTOS
        }
    }
    val normalizedDetailStyle = normalizeHomeGridStyle(detailGridStyle)
    val useHomeRows = detailTab == PersonDetailTab.PHOTOS &&
        !detailListView &&
        (normalizedDetailStyle == "mosaic" || normalizedDetailStyle == "masonry")
    val showBackToTop by remember(detailTab, useHomeRows, gridState, rowListState, reviewListState) {
        derivedStateOf {
            when {
                detailTab == PersonDetailTab.REVIEW ->
                    reviewListState.firstVisibleItemIndex > 4 || reviewListState.firstVisibleItemScrollOffset > 1200
                useHomeRows ->
                    rowListState.firstVisibleItemIndex > 4 || rowListState.firstVisibleItemScrollOffset > 1200
                else ->
                    gridState.firstVisibleItemIndex > 4 || gridState.firstVisibleItemScrollOffset > 1200
            }
        }
    }
    val showDetailFilterRow = rememberAutoHideGridFilterRow(
        gridState = gridState,
        enabled = !useHomeRows,
        resetKey = person.id
    )
    var photoFilter by remember(person.id) { mutableStateOf(PersonPhotoFilter.ALL) }
    var dateFilter by remember(person.id) { mutableStateOf(PersonDateFilter.ANY) }
    var selectedFolderFilter by remember(person.id) { mutableStateOf<String?>(null) }
    var showDatePickerDialog by remember { mutableStateOf(false) }
    var showFolderPickerDialog by remember { mutableStateOf(false) }
    var showWithPeopleDialog by remember { mutableStateOf(false) }
    var selectedCoPersonIds by remember(person.id) { mutableStateOf<Set<String>>(emptySet()) }
    var exactComboOnly by remember(person.id) { mutableStateOf(false) }
    var sharedUrisWithSelected by remember(person.id) { mutableStateOf<Set<String>?>(null) }
    var selectedMediaUris by remember(person.id) { mutableStateOf<Set<String>>(emptySet()) }
    val inSelectionMode = selectedMediaUris.isNotEmpty()

    LaunchedEffect(selectedCoPersonIds, exactComboOnly, person.id) {
        sharedUrisWithSelected = if (selectedCoPersonIds.isEmpty()) {
            null
        } else {
            loadSharedUris(selectedCoPersonIds.toList(), exactComboOnly)
        }
    }

    val baseItems = remember(faces, mediaUris, photoByUri, person.id, person.petConfidence, person.engineId) {
        val faceBacked = faces.mapNotNull { face -> photoByUri[face.mediaUri]?.let { face to it } }
            .distinctBy { it.second.uri }
        if (faceBacked.isNotEmpty()) {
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
    }

    val availableFolders = remember(baseItems) {
        val counts = LinkedHashMap<String, Int>()
        for ((_, item) in baseItems) {
            val folder = item.relativePath.trim('/').substringAfterLast('/').trim()
            if (folder.isNotEmpty()) counts[folder] = (counts[folder] ?: 0) + 1
        }
        counts.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    val orderedItems = remember(
        baseItems,
        photoFilter,
        dateFilter,
        selectedFolderFilter,
        soloMediaUris,
        groupMediaUris,
        sharedUrisWithSelected,
        detailSortOrder,
        randomSeed
    ) {
        val byCo = sharedUrisWithSelected?.let { allowed -> baseItems.filter { it.second.uri in allowed } } ?: baseItems
        val byScope = when (photoFilter) {
            PersonPhotoFilter.ALL -> byCo
            PersonPhotoFilter.SOLO -> byCo.filter { it.second.uri in soloMediaUris }
            PersonPhotoFilter.GROUP -> byCo.filter { it.second.uri in groupMediaUris }
        }
        val byDate = if (dateFilter == PersonDateFilter.ANY) {
            byScope
        } else {
            byScope.filter { (_, item) ->
                val ts = item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L)
                dateFilter.matches(ts)
            }
        }
        val folder = selectedFolderFilter
        val filteredList = if (folder == null) byDate
        else byDate.filter { (_, item) ->
            item.relativePath.trim('/').substringAfterLast('/').equals(folder, ignoreCase = true)
        }
        when {
            RandomSortOrder.isRandom(detailSortOrder) -> filteredList.shuffled(java.util.Random(randomSeed))
            detailSortOrder == "date_taken_asc" -> filteredList.sortedBy { (_, item) ->
                item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L)
            }
            detailSortOrder == "date_added_asc" -> filteredList.sortedBy { it.second.dateAddedSeconds }
            detailSortOrder == "date_added_desc" -> filteredList.sortedByDescending { it.second.dateAddedSeconds }
            detailSortOrder == "name_asc" -> filteredList.sortedBy { it.second.name.lowercase(Locale.getDefault()) }
            detailSortOrder == "name_desc" -> filteredList.sortedByDescending { it.second.name.lowercase(Locale.getDefault()) }
            detailSortOrder == "size_asc" -> filteredList.sortedBy { it.second.sizeBytes }
            detailSortOrder == "size_desc" -> filteredList.sortedByDescending { it.second.sizeBytes }
            else -> filteredList.sortedByDescending { (_, item) ->
                item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L)
            }
        }
    }
    val orderedMedia = remember(orderedItems) { orderedItems.map { it.second } }
    val visibleUris = remember(orderedMedia) { orderedMedia.mapTo(LinkedHashSet()) { it.uri } }
    LaunchedEffect(visibleUris) {
        if (selectedMediaUris.isNotEmpty()) {
            val pruned = selectedMediaUris.intersect(visibleUris)
            if (pruned != selectedMediaUris) selectedMediaUris = pruned
        }
    }
    BackHandler(enabled = inSelectionMode) {
        selectedMediaUris = emptySet()
    }
    val slideSelectionController = remember(person.id) { HomeSlideSelectionController() }
    SideEffect {
        slideSelectionController.updateSelection(
            selectedUris = selectedMediaUris,
            onSelectionChange = { selectedMediaUris = it },
            onTap = { item ->
                if (selectedMediaUris.isNotEmpty()) {
                    selectedMediaUris = if (item.uri in selectedMediaUris) {
                        selectedMediaUris - item.uri
                    } else {
                        selectedMediaUris + item.uri
                    }
                } else {
                    onOpenPhoto(item, orderedMedia)
                }
            },
            orderedMedia = orderedMedia
        )
    }

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomClearance = PEOPLE_FLOATING_BAR_CLEARANCE + navBarBottom

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (inSelectionMode) {
                val allSelected = visibleUris.isNotEmpty() && visibleUris.all { it in selectedMediaUris }
                PeopleFloatingSelectionTopBar(
                    selectedCount = selectedMediaUris.size,
                    allSelected = allSelected,
                    onClose = { selectedMediaUris = emptySet() },
                    onToggleSelectAll = {
                        selectedMediaUris = if (allSelected) emptySet() else visibleUris
                    },
                    testTag = "person_detail_selection_top_bar"
                )
            } else PeopleFloatingTopBarContainer(testTag = "person_detail_floating_top_bar") {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                PeopleFaceThumbnail(
                    mediaUri = person.portraitUri,
                    faceIndex = person.portraitFaceIndex,
                    engineId = person.engineId,
                    bounds = person.portraitBounds,
                    fallbackText = person.displayName,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onRename)
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = when {
                            person.displayName.isNotBlank() && person.isMe -> "${person.displayName} · Me"
                            person.isMe -> "Me"
                            person.displayName.isNotBlank() -> person.displayName
                            else -> "Add name"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    val petBadge = if (person.isPet) {
                        val sp = person.petSpecies.replaceFirstChar { it.uppercase() }
                        if (sp.isNotBlank()) "$sp · " else "Pet · "
                    } else ""
                    val subtitleText = when (detailTab) {
                        PersonDetailTab.FACES -> "$petBadge${orderedMedia.size} faces"
                        PersonDetailTab.REVIEW -> "$petBadge${reviewSuggestions.size} to review"
                        PersonDetailTab.PHOTOS -> "$petBadge${orderedMedia.size} photos"
                    }
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                if (detailTab != PersonDetailTab.REVIEW) {
                    IconButton(
                        onClick = { showDetailViewOptions = true },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("person_detail_view_options_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = "View options",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "More",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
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
                            text = { Text(if (person.isPinned) "Unpin" else "Pin to top") },
                            leadingIcon = { Icon(Icons.Outlined.Star, null) },
                            onClick = { menuExpanded = false; onTogglePin() }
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

            // Single Auto-Hiding Centered Filter Row (With, Date, Folder, Relations, Notes)
            AnimatedVisibility(
                visible = showDetailFilterRow && !inSelectionMode && detailTab != PersonDetailTab.REVIEW,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                val withPillLabel = remember(selectedCoPersonIds, exactComboOnly, allPeople) {
                    when {
                        selectedCoPersonIds.isEmpty() -> "With"
                        selectedCoPersonIds.size == 1 -> {
                            val other = allPeople.firstOrNull { it.id == selectedCoPersonIds.first() }
                            val name = other?.displayName?.ifBlank { if (other.isMe) "Me" else "Unnamed" } ?: "1"
                            if (exactComboOnly) "Just us · $name" else "With $name"
                        }
                        else -> if (exactComboOnly) "Just us (${selectedCoPersonIds.size})" else "With (${selectedCoPersonIds.size})"
                    }
                }
                CenteredScrollablePillRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    spacing = 8.dp,
                    outlinedRow = false
                ) {
                    PersonPhotoFilter.entries.forEach { f ->
                        PeopleMinimalPill(
                            label = f.label,
                            selected = photoFilter == f,
                            onClick = { photoFilter = f }
                        )
                    }
                    if (allPeople.size > 1) {
                        PeopleMinimalPill(
                            label = withPillLabel,
                            selected = selectedCoPersonIds.isNotEmpty(),
                            onClear = if (selectedCoPersonIds.isNotEmpty()) ({
                                selectedCoPersonIds = emptySet()
                                exactComboOnly = false
                            }) else null,
                            onClick = { onLoadCoAppearances(); showWithPeopleDialog = true }
                        )
                    }
                    PeopleMinimalPill(
                        label = if (dateFilter == PersonDateFilter.ANY) "Date" else dateFilter.label,
                        selected = dateFilter != PersonDateFilter.ANY,
                        onClear = if (dateFilter != PersonDateFilter.ANY) ({ dateFilter = PersonDateFilter.ANY }) else null,
                        onClick = { showDatePickerDialog = true }
                    )
                    if (availableFolders.size > 1) {
                        PeopleMinimalPill(
                            label = selectedFolderFilter ?: "Folder",
                            selected = selectedFolderFilter != null,
                            onClear = if (selectedFolderFilter != null) ({ selectedFolderFilter = null }) else null,
                            onClick = { showFolderPickerDialog = true }
                        )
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
            }

            if (detailTab == PersonDetailTab.REVIEW) {
                if (reviewSuggestions.isEmpty() && isLoadingReviewSuggestions) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = bottomClearance),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (reviewSuggestions.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = bottomClearance),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(38.dp)
                            )
                            Text(
                                text = "No review suggestions",
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    val safeReviewSuggestions = remember(reviewSuggestions) {
                        reviewSuggestions.distinctBy { "${it.face.mediaUri}#${it.face.faceIndex}" }
                    }
                    var selectedReviewKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
                    val isReviewSelectionMode = selectedReviewKeys.isNotEmpty()
                    BackHandler(enabled = isReviewSelectionMode) { selectedReviewKeys = emptySet() }

                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            state = reviewListState,
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = if (isReviewSelectionMode) 68.dp else 6.dp,
                                bottom = bottomClearance + 16.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("person_detail_review_list")
                        ) {
                            items(
                                safeReviewSuggestions,
                                key = { "${it.face.mediaUri}#${it.face.faceIndex}" }
                            ) { suggestion ->
                                val reviewKey = "${suggestion.face.mediaUri}#${suggestion.face.faceIndex}"
                                val isReviewSelected = reviewKey in selectedReviewKeys
                                val photoItem = photoByUri[suggestion.face.mediaUri]
                                val faceBounds = remember(suggestion.face) {
                                    android.graphics.RectF(
                                        suggestion.face.boxLeft,
                                        suggestion.face.boxTop,
                                        suggestion.face.boxRight,
                                        suggestion.face.boxBottom
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isReviewSelected) {
                                        MaterialTheme.colorScheme.surfaceContainerHighest
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    border = if (isReviewSelected) {
                                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface)
                                    } else null,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .combinedClickable(
                                            onClick = {
                                                if (isReviewSelectionMode) {
                                                    selectedReviewKeys = if (isReviewSelected) {
                                                        selectedReviewKeys - reviewKey
                                                    } else {
                                                        selectedReviewKeys + reviewKey
                                                    }
                                                }
                                            },
                                            onLongClick = {
                                                selectedReviewKeys = if (isReviewSelected) {
                                                    selectedReviewKeys - reviewKey
                                                } else {
                                                    selectedReviewKeys + reviewKey
                                                }
                                            }
                                        )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            PeopleFaceThumbnail(
                                                mediaUri = suggestion.face.mediaUri,
                                                faceIndex = suggestion.face.faceIndex,
                                                engineId = suggestion.face.engineId,
                                                bounds = faceBounds,
                                                fallbackText = suggestion.sourcePersonName,
                                                modifier = Modifier
                                                    .size(64.dp)
                                                    .clip(CircleShape)
                                                    .then(
                                                        if (photoItem != null) {
                                                            Modifier.clickable {
                                                                onOpenPhoto(photoItem, listOf(photoItem))
                                                            }
                                                        } else {
                                                            Modifier
                                                        }
                                                    )
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Text(
                                                    text = "${suggestion.similarityPercent}% match",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                val sourceLabel = when {
                                                    suggestion.sourcePersonName.isNotBlank() ->
                                                        "Currently ${suggestion.sourcePersonName}"
                                                    suggestion.sourcePersonFaceCount > 1 ->
                                                        "Unnamed · ${suggestion.sourcePersonFaceCount} faces"
                                                    else -> "Unassigned face"
                                                }
                                                Text(
                                                    text = sourceLabel,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            PeopleMinimalPill(
                                                label = "Same person",
                                                selected = true,
                                                onClick = { onConfirmReviewSuggestion(suggestion) },
                                                modifier = Modifier.weight(1f)
                                            )
                                            PeopleMinimalPill(
                                                label = "Different",
                                                selected = false,
                                                onClick = { onDismissReviewSuggestion(suggestion) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (isReviewSelectionMode) {
                            CollectionSelectionTopBar(
                                selectedCount = selectedReviewKeys.size,
                                allSelected = safeReviewSuggestions.isNotEmpty() && selectedReviewKeys.size == safeReviewSuggestions.size,
                                onClose = { selectedReviewKeys = emptySet() },
                                onToggleSelectAll = {
                                    selectedReviewKeys = if (selectedReviewKeys.size == safeReviewSuggestions.size) {
                                        emptySet()
                                    } else {
                                        safeReviewSuggestions.map { "${it.face.mediaUri}#${it.face.faceIndex}" }.toSet()
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                            CollectionSelectionActionBar(
                                actions = listOf(
                                    CatalogueSelectionAction(
                                        label = "Same person",
                                        icon = Icons.Outlined.Check,
                                        onClick = {
                                            val targets = safeReviewSuggestions.filter { "${it.face.mediaUri}#${it.face.faceIndex}" in selectedReviewKeys }
                                            selectedReviewKeys = emptySet()
                                            targets.forEach(onConfirmReviewSuggestion)
                                        }
                                    ),
                                    CatalogueSelectionAction(
                                        label = "Different",
                                        icon = Icons.Outlined.Close,
                                        onClick = {
                                            val targets = safeReviewSuggestions.filter { "${it.face.mediaUri}#${it.face.faceIndex}" in selectedReviewKeys }
                                            selectedReviewKeys = emptySet()
                                            targets.forEach(onDismissReviewSuggestion)
                                        }
                                    )
                                ),
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                                    .padding(bottom = bottomClearance)
                            )
                        }
                        HomeFastScrollbar(
                            listState = reviewListState,
                            topContentPadding = 6.dp,
                            bottomContentPadding = bottomClearance + 16.dp,
                            thumbColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (orderedItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = bottomClearance),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No matching photos",
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                val orderedFaces = remember(orderedItems) { orderedItems.map { it.first } }
                if (detailTab == PersonDetailTab.PHOTOS) {
                    PrefetchUpcomingMediaThumbnails(
                        media = orderedMedia,
                        visibleLastIndexProvider = {
                            if (useHomeRows) {
                                (rowListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) * detailGridColumns.coerceIn(1, 6)
                            } else {
                                gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                            }
                        }
                    )
                } else {
                    PrefetchUpcomingFaceThumbnails(
                        faces = orderedFaces,
                        visibleLastIndexProvider = {
                            gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                        }
                    )
                }
                // Warm all face crops for this person cooperatively in the background (uncapped, idle-aware, cancellable)
                val appCtx = LocalContext.current.applicationContext
                LaunchedEffect(person.id, orderedFaces) {
                    if (orderedFaces.isNotEmpty()) {
                        delay(250L)
                        com.amresalehin.emre.people.data.FaceThumbnailFetcher.prewarmFaceThumbnailsAsync(
                            context = appCtx,
                            faces = orderedFaces
                        )
                    }
                }
                val (detailSections, detailFastScrollSections) = remember(orderedItems, detailGroupBy, detailTab) {
                    val fastOut = ArrayList<FastScrollSection>()
                    if (detailGroupBy == "none") {
                        val title = if (detailTab == PersonDetailTab.FACES) "All faces" else "All photos"
                        val monthFmt = SimpleDateFormat("MMM yyyy", Locale.getDefault())
                        var lastLabel: String? = null
                        orderedItems.forEachIndexed { idx, (_, mediaItem) ->
                            val ts = mediaItem.dateTakenMillis.takeIf { it > 0L } ?: (mediaItem.dateAddedSeconds * 1000L)
                            val label = if (ts > 0L) monthFmt.format(Date(ts)) else ""
                            if (label.isNotBlank() && label != lastLabel) {
                                fastOut.add(FastScrollSection(itemIndex = idx + 1, label = label))
                                lastLabel = label
                            }
                        }
                        listOf(title to orderedItems) to fastOut
                    } else {
                        val fmt = when (detailGroupBy) {
                            "day" -> SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault())
                            "month" -> SimpleDateFormat("MMMM yyyy", Locale.getDefault())
                            "year" -> SimpleDateFormat("yyyy", Locale.getDefault())
                            else -> null
                        }
                        val map = LinkedHashMap<String, MutableList<Pair<StoredFace, MediaItem>>>()
                        for (pair in orderedItems) {
                            val item = pair.second
                            val ts = item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L)
                            val key = when (detailGroupBy) {
                                "day", "month", "year" -> if (ts > 0L && fmt != null) fmt.format(Date(ts)) else "Unknown"
                                "folder" -> item.relativePath.trim('/').substringAfterLast('/').ifBlank { "Root" }
                                "initial" -> item.name.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
                                else -> ""
                            }
                            map.getOrPut(key) { ArrayList() }.add(pair)
                        }
                        var runningIndex = 0
                        val sectionsList = map.entries.map { (k, v) ->
                            fastOut.add(FastScrollSection(itemIndex = runningIndex, label = k))
                            runningIndex += 1 + v.size
                            k to v.toList()
                        }
                        sectionsList to fastOut
                    }
                }
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    if (useHomeRows) {
                        val cols = detailGridColumns.coerceIn(1, 6)
                        val isTrueMosaic = normalizedDetailStyle == "mosaic"
                        val containerWidth = (maxWidth - 16.dp).coerceAtLeast(1.dp)
                        // Mosaic/masonry rows open the photo directly on tap
                        val (sectionRows, rowFastScrollSections) = remember(detailSections, cols, isTrueMosaic) {
                            val builtRows = ArrayList<Triple<String, List<Pair<StoredFace, MediaItem>>, List<List<MediaItem>>>>(detailSections.size)
                            val fastSections = ArrayList<FastScrollSection>()
                            var idx = 0
                            detailSections.forEach { (header, sectionItems) ->
                                val media = sectionItems.map { it.second }
                                val rows = if (isTrueMosaic) packTrueMosaicRows(media, cols) else media.chunked(cols)
                                fastSections.add(FastScrollSection(label = header, itemIndex = idx))
                                idx += 1 + rows.size
                                builtRows.add(Triple(header, sectionItems, rows))
                            }
                            builtRows to fastSections
                        }
                        LazyColumn(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            state = rowListState,
                            contentPadding = PaddingValues(
                                start = 8.dp,
                                end = 8.dp,
                                top = 4.dp,
                                bottom = bottomClearance + 12.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .then(rememberSlideSelectionGestureModifier(slideSelectionController, rowListState))
                        ) {
                            sectionRows.forEachIndexed { sectionIndex, (header, sectionItems, rows) ->
                                item(key = "person_sec_${header}_$sectionIndex") {
                                    val allSectionSelected = sectionItems.isNotEmpty() && sectionItems.all { it.second.uri in selectedMediaUris }
                                    SectionSelectAllHeader(
                                        title = header,
                                        itemCount = sectionItems.size,
                                        allSelected = allSectionSelected,
                                        onToggleSelectGroup = {
                                            val uris = sectionItems.mapTo(HashSet()) { it.second.uri }
                                            selectedMediaUris = if (allSectionSelected) {
                                                selectedMediaUris - uris
                                            } else {
                                                selectedMediaUris + uris
                                            }
                                        },
                                        modifier = Modifier
                                            .padding(horizontal = 4.dp, vertical = 4.dp)
                                            .testTag("person_detail_group_header_$sectionIndex")
                                    )
                                }
                                items(
                                    count = rows.size,
                                    key = { rIdx -> "person_row_${sectionIndex}_${rows[rIdx].first().uri}" },
                                    contentType = { rIdx ->
                                        val rowSize = rows[rIdx].size
                                        if (isTrueMosaic) "person_mosaic_quilt_$rowSize" else "person_masonry_row_$rowSize"
                                    }
                                ) { rowIndex ->
                                    val rowItems = rows[rowIndex]
                                    if (isTrueMosaic) {
                                        TrueMosaicRow(
                                            items = rowItems,
                                            containerWidth = containerWidth,
                                            columns = cols,
                                            blockIndex = rowIndex,
                                            isLastRowInGroup = (rowIndex == rows.lastIndex),
                                            selectedUris = selectedMediaUris,
                                            dragSelectionController = slideSelectionController,
                                            onLongPress = { item -> selectedMediaUris = selectedMediaUris + item.uri },
                                            onToggleSelection = { item ->
                                                selectedMediaUris = if (item.uri in selectedMediaUris) {
                                                    selectedMediaUris - item.uri
                                                } else {
                                                    selectedMediaUris + item.uri
                                                }
                                            },
                                            onOpen = { item -> onOpenPhoto(item, orderedMedia) }
                                        )
                                    } else {
                                        JustifiedMosaicRow(
                                            items = rowItems,
                                            containerWidth = containerWidth,
                                            rowIndex = rowIndex,
                                            isSquare = false,
                                            selectedUris = selectedMediaUris,
                                            dragSelectionController = slideSelectionController,
                                            onLongPress = { item -> selectedMediaUris = selectedMediaUris + item.uri },
                                            onToggleSelection = { item ->
                                                selectedMediaUris = if (item.uri in selectedMediaUris) {
                                                    selectedMediaUris - item.uri
                                                } else {
                                                    selectedMediaUris + item.uri
                                                }
                                            },
                                            onOpen = { item -> onOpenPhoto(item, orderedMedia) }
                                        )
                                    }
                                }
                            }
                        }
                        HomeFastScrollbar(
                            listState = rowListState,
                            topContentPadding = 4.dp,
                            bottomContentPadding = bottomClearance + 12.dp,
                            thumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            sections = rowFastScrollSections
                        )
                    } else {
                        LazyVerticalGrid(
                            flingBehavior = rememberGalleryFlingBehavior(),
                            state = gridState,
                            columns = GridCells.Fixed(if (detailListView) 1 else detailGridColumns.coerceIn(1, 6)),
                            contentPadding = PaddingValues(
                                start = if (detailListView) 12.dp else 6.dp,
                                end = if (detailListView) 12.dp else 6.dp,
                                top = 4.dp,
                                bottom = bottomClearance + 12.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(if (detailListView) 0.dp else 4.dp),
                            verticalArrangement = Arrangement.spacedBy(if (detailListView) 8.dp else 4.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .then(rememberSlideSelectionGestureModifier(slideSelectionController, gridState))
                        ) {
                            detailSections.forEachIndexed { sectionIndex, (header, sectionItems) ->
                                item(
                                    key = "person_sec_${header}_$sectionIndex",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    val allSectionSelected = sectionItems.isNotEmpty() && sectionItems.all { it.second.uri in selectedMediaUris }
                                    SectionSelectAllHeader(
                                        title = header,
                                        itemCount = sectionItems.size,
                                        allSelected = allSectionSelected,
                                        onToggleSelectGroup = {
                                            val uris = sectionItems.mapTo(HashSet()) { it.second.uri }
                                            selectedMediaUris = if (allSectionSelected) {
                                                selectedMediaUris - uris
                                            } else {
                                                selectedMediaUris + uris
                                            }
                                        },
                                        modifier = Modifier
                                            .padding(horizontal = 4.dp, vertical = 4.dp)
                                            .testTag("person_detail_group_header_$sectionIndex")
                                    )
                                }
                                items(sectionItems, key = { it.second.uri }) { (face, item) ->
                                    val ratio = when {
                                        detailTab == PersonDetailTab.FACES -> 1f
                                        normalizedDetailStyle == "masonry" && item.width > 0 && item.height > 0 ->
                                            (item.width.toFloat() / item.height.toFloat()).coerceIn(0.65f, 1.5f)
                                        else -> 1f
                                    }
                                    PersonDetailMediaTile(
                                        person = person,
                                        face = face,
                                        item = item,
                                        detailTab = detailTab,
                                        aspectRatio = ratio,
                                        listView = detailListView,
                                        isSelected = item.uri in selectedMediaUris,
                                        inSelectionMode = inSelectionMode,
                                        slideSelectionController = slideSelectionController,
                                        onOpenAction = { actionFace = face }
                                    )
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
        }

        CollectionBackToTopButton(
            visible = showBackToTop,
            onClick = {
                scope.launch {
                    when {
                        detailTab == PersonDetailTab.REVIEW -> reviewListState.scrollToItem(0)
                        useHomeRows -> rowListState.scrollToItem(0)
                        else -> gridState.scrollToItem(0)
                    }
                }
            },
            bottomPadding = bottomClearance + 8.dp
        )

        if (inSelectionMode) {
            val selectedFaceItems = remember(orderedItems, selectedMediaUris) {
                orderedItems.filter { it.second.uri in selectedMediaUris }
            }
            val selectedFacePairs = remember(selectedFaceItems) {
                selectedFaceItems.map { it.first.mediaUri to it.first.faceIndex }
            }
            val actions = buildList {
                add(
                    PeopleSelectionAction(
                        label = "Move",
                        icon = Icons.Outlined.DriveFileMove,
                        testTag = "person_detail_selection_move",
                        onClick = {
                            val pairs = selectedFacePairs
                            selectedMediaUris = emptySet()
                            onBulkMoveFaces(pairs)
                        }
                    )
                )
                add(
                    PeopleSelectionAction(
                        label = "Split",
                        icon = Icons.Outlined.Person,
                        testTag = "person_detail_selection_split",
                        onClick = {
                            val pairs = selectedFacePairs
                            selectedMediaUris = emptySet()
                            onBulkSplitFaces(pairs)
                        }
                    )
                )
                if (selectedFaceItems.size == 1) {
                    add(
                        PeopleSelectionAction(
                            label = "Cover",
                            icon = Icons.Outlined.Photo,
                            testTag = "person_detail_selection_cover",
                            onClick = {
                                val targetFace = selectedFaceItems.first().first
                                selectedMediaUris = emptySet()
                                onSetCover(targetFace)
                            }
                        )
                    )
                }
                add(
                    PeopleSelectionAction(
                        label = "Remove",
                        icon = Icons.Outlined.DeleteOutline,
                        testTag = "person_detail_selection_remove",
                        onClick = {
                            val pairs = selectedFacePairs
                            selectedMediaUris = emptySet()
                            onBulkRemoveFaces(pairs)
                        }
                    )
                )
            }
            PeopleFloatingSelectionActionBar(
                actions = actions,
                barTestTag = "person_detail_selection_action_bar",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        } else {
            PersonDetailFloatingNavigationBar(
                current = detailTab,
                onSelect = { tab ->
                    if (tab == PersonDetailTab.REVIEW) {
                        selectedMediaUris = emptySet()
                    }
                    detailTab = tab
                },
                showReviewTab = reviewSuggestions.isNotEmpty(),
                reviewBadgeCount = reviewSuggestions.size,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }

    if (showDatePickerDialog) {
        AlertDialog(
            onDismissRequest = { showDatePickerDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Date", style = MaterialTheme.typography.titleMedium) },
            text = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PersonDateFilter.entries.forEach { opt ->
                        PeopleMinimalPill(
                            label = opt.label,
                            selected = dateFilter == opt,
                            onClick = {
                                dateFilter = opt
                                showDatePickerDialog = false
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDatePickerDialog = false }) { Text("Done") }
            }
        )
    }

    if (showFolderPickerDialog) {
        AlertDialog(
            onDismissRequest = { showFolderPickerDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Folder", style = MaterialTheme.typography.titleMedium) },
            text = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PeopleMinimalPill(
                        label = "All folders",
                        selected = selectedFolderFilter == null,
                        onClick = {
                            selectedFolderFilter = null
                            showFolderPickerDialog = false
                        }
                    )
                    availableFolders.forEach { (folder, count) ->
                        PeopleMinimalPill(
                            label = "$folder ($count)",
                            selected = selectedFolderFilter == folder,
                            onClick = {
                                selectedFolderFilter = folder
                                showFolderPickerDialog = false
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFolderPickerDialog = false }) { Text("Done") }
            }
        )
    }

    if (showDetailViewOptions) {
        HomeViewOptionsBottomSheet(
            sortOrder = detailSortOrder,
            groupBy = detailGroupBy,
            gridColumns = detailGridColumns,
            gridStyle = detailGridStyle,
            onSortOrderChange = { detailSortOrder = it },
            onGroupByChange = { detailGroupBy = it },
            onGridColumnsChange = { detailGridColumns = it },
            onGridStyleChange = { detailGridStyle = it },
            onDismiss = { showDetailViewOptions = false },
            showListOption = true,
            listViewSelected = detailListView,
            onListViewSelected = { detailListView = it },
            hideFolderSortSection = true,
            resetGridColumns = gridColumns.coerceIn(2, 5)
        )
    }

    if (showWithPeopleDialog) {
        var withQuery by remember(person.id) { mutableStateOf("") }
        val coCountById = remember(coAppearances) {
            coAppearances.associate { it.person.id to it.sharedPhotoCount }
        }
        val orderedOtherPeople = remember(allPeople, coAppearances, person.id) {
            val topCo = coAppearances.map { it.person }.filter { it.id != person.id }
            val coIds = topCo.mapTo(LinkedHashSet()) { it.id }
            val rest = allPeople.filter { it.id != person.id && it.id !in coIds }
            (topCo + rest).distinctBy { it.id }
        }
        val filteredOtherPeople = remember(orderedOtherPeople, withQuery) {
            val q = withQuery.trim()
            if (q.isEmpty()) {
                orderedOtherPeople
            } else {
                orderedOtherPeople.filter { other ->
                    val name = other.displayName.ifBlank { if (other.isMe) "Me" else "Unnamed" }
                    name.contains(q, ignoreCase = true)
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showWithPeopleDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("With", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (orderedOtherPeople.size > 6) {
                        PeopleSheetSearchField(
                            value = withQuery,
                            onValueChange = { withQuery = it },
                            placeholder = "Filter people"
                        )
                    }
                    if (selectedCoPersonIds.isNotEmpty()) {
                        PeopleMinimalPill(
                            label = "Just us",
                            selected = exactComboOnly,
                            onClick = { exactComboOnly = !exactComboOnly }
                        )
                    }
                    if (filteredOtherPeople.isEmpty()) {
                        Text(
                            text = "No matching people",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filteredOtherPeople, key = { it.id }) { other ->
                                val isSelected = other.id in selectedCoPersonIds
                                val baseName = other.displayName.ifBlank { if (other.isMe) "Me" else "Unnamed" }
                                val sharedCount = coCountById[other.id]
                                val label = if (sharedCount != null) "$baseName ($sharedCount)" else baseName
                                val pillBg = if (isSelected) {
                                    MaterialTheme.colorScheme.inverseSurface
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                }
                                val pillFg = if (isSelected) {
                                    MaterialTheme.colorScheme.inverseOnSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = pillBg,
                                    contentColor = pillFg,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedCoPersonIds = if (isSelected) {
                                                selectedCoPersonIds - other.id
                                            } else {
                                                selectedCoPersonIds + other.id
                                            }
                                            if (selectedCoPersonIds.isEmpty()) exactComboOnly = false
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        PeopleFaceThumbnail(
                                            mediaUri = other.portraitUri,
                                            faceIndex = other.portraitFaceIndex,
                                            engineId = other.engineId,
                                            bounds = other.portraitBounds,
                                            fallbackText = baseName,
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(CircleShape)
                                        )
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Outlined.Check,
                                                contentDescription = "Selected",
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = if (selectedCoPersonIds.isNotEmpty()) {
                {
                    TextButton(
                        onClick = {
                            selectedCoPersonIds = emptySet()
                            exactComboOnly = false
                            showWithPeopleDialog = false
                        }
                    ) { Text("Clear") }
                }
            } else null,
            confirmButton = {
                TextButton(onClick = { showWithPeopleDialog = false }) { Text("Done") }
            }
        )
    }

    actionFace?.let { face ->
        val mediaItem = photoByUri[face.mediaUri]
        val isCurrentCover = person.portraitUri == face.mediaUri && person.portraitFaceIndex == face.faceIndex
        val dateText = remember(mediaItem?.dateTakenMillis, mediaItem?.dateAddedSeconds) {
            val ts = mediaItem?.dateTakenMillis?.takeIf { it > 0L }
                ?: mediaItem?.dateAddedSeconds?.takeIf { it > 0L }?.times(1000L)
                ?: 0L
            if (ts > 0L) SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(ts)) else ""
        }
        AlertDialog(
            onDismissRequest = { actionFace = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    PeopleFaceThumbnail(
                        mediaUri = face.mediaUri,
                        faceIndex = face.faceIndex,
                        engineId = face.engineId,
                        bounds = android.graphics.RectF(face.boxLeft, face.boxTop, face.boxRight, face.boxBottom),
                        fallbackText = person.displayName,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (detailTab == PersonDetailTab.FACES) "Face options" else "Photo options",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val subtitle = listOfNotNull(
                            if (isCurrentCover) "Current cover" else null,
                            dateText.ifBlank { null },
                            mediaItem?.name?.ifBlank { null }
                        ).joinToString(" · ")
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mediaItem != null) {
                        PeopleMinimalPill(
                            label = "Open photo",
                            onClick = {
                                actionFace = null
                                onOpenPhoto(mediaItem, orderedMedia)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    PeopleMinimalPill(
                        label = if (isCurrentCover) "Current cover" else "Set as cover",
                        selected = isCurrentCover,
                        onClick = {
                            actionFace = null
                            if (!isCurrentCover) onSetCover(face)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    PeopleMinimalPill(
                        label = "Move to another person",
                        onClick = {
                            actionFace = null
                            onBulkMoveFaces(listOf(face.mediaUri to face.faceIndex))
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    PeopleMinimalPill(
                        label = "Split into new person",
                        onClick = {
                            actionFace = null
                            onBulkSplitFaces(listOf(face.mediaUri to face.faceIndex))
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
private fun PrefetchUpcomingFaceThumbnails(
    faces: List<StoredFace>,
    visibleLastIndexProvider: () -> Int,
    prefetchCount: Int = 24
) {
    val appContext = LocalContext.current.applicationContext
    val currentFaces by androidx.compose.runtime.rememberUpdatedState(faces)
    LaunchedEffect(appContext, prefetchCount) {
        val imageLoader = coil.Coil.imageLoader(appContext)
        val prefetchedKeys = LinkedHashSet<String>(128)
        snapshotFlow {
            visibleLastIndexProvider() to currentFaces.size
        }
            .distinctUntilChanged()
            .collect { (lastIdx, _) ->
                val list = currentFaces
                if (list.isEmpty() || lastIdx < 0) return@collect
                val start = lastIdx.coerceIn(0, list.lastIndex)
                val end = (start + prefetchCount).coerceAtMost(list.lastIndex)
                for (i in start..end) {
                    val f = list[i]
                    val key = "${f.engineId}|${f.mediaUri}#${f.faceIndex}"
                    if (prefetchedKeys.add(key)) {
                        imageLoader.enqueue(
                            ThumbnailUtils.buildFaceThumbnailRequest(
                                context = appContext,
                                mediaUri = f.mediaUri,
                                faceIndex = f.faceIndex,
                                engineId = f.engineId,
                                bounds = android.graphics.RectF(f.boxLeft, f.boxTop, f.boxRight, f.boxBottom)
                            )
                        )
                    }
                }
                if (prefetchedKeys.size > 256) prefetchedKeys.clear()
            }
    }
}

@Composable
private fun PersonDetailMediaTile(
    person: PersonSummary,
    face: StoredFace,
    item: MediaItem,
    detailTab: PersonDetailTab,
    aspectRatio: Float,
    listView: Boolean,
    isSelected: Boolean,
    inSelectionMode: Boolean,
    slideSelectionController: HomeSlideSelectionController,
    onOpenAction: () -> Unit
) {
    if (listView) {
        val dateFmt = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
        val ts = item.dateTakenMillis.takeIf { it > 0L } ?: (item.dateAddedSeconds * 1000L)
        val dateText = remember(ts) { if (ts > 0L) dateFmt.format(Date(ts)) else "" }
        val folderText = remember(item.relativePath) {
            item.relativePath.trim('/').substringAfterLast('/').trim()
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(
                if (isSelected) 1.5.dp else 1.dp,
                if (isSelected) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .then(rememberSlideSelectionTargetModifier(item, slideSelectionController))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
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
                        val context = LocalContext.current
                        val thumbRequest = remember(item.uri, item.dateModifiedSeconds, item.sizeBytes, item.durationMillis, item.isVideo, context) {
                            ThumbnailUtils.buildThumbnailRequest(
                                context = context,
                                uri = item.uri,
                                cacheVersion = ThumbnailUtils.thumbnailVersionToken(item)
                            )
                        }
                        AsyncImage(
                            model = thumbRequest,
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                    val isCurrentCover = detailTab == PersonDetailTab.FACES &&
                        person.portraitUri == face.mediaUri &&
                        person.portraitFaceIndex == face.faceIndex
                    val meta = listOfNotNull(
                        if (isCurrentCover) "Cover" else null,
                        dateText.ifBlank { null },
                        folderText.ifBlank { null }
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
                if (isSelected) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(22.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected",
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                } else if (inSelectionMode) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(22.dp)
                    ) {}
                } else {
                    IconButton(
                        onClick = onOpenAction,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "Photo options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .then(rememberSlideSelectionTargetModifier(item, slideSelectionController))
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
                val context = LocalContext.current
                val thumbRequest = remember(item.uri, item.dateModifiedSeconds, item.sizeBytes, item.durationMillis, item.isVideo, context) {
                    ThumbnailUtils.buildThumbnailRequest(
                        context = context,
                        uri = item.uri,
                        cacheVersion = ThumbnailUtils.thumbnailVersionToken(item)
                    )
                }
                AsyncImage(
                    model = thumbRequest,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.28f))
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(22.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = "Selected",
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            } else if (inSelectionMode) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.28f),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(22.dp)
                ) {}
            } else {
                Surface(
                    shape = CircleShape,
                    color = Color.Transparent,
                    contentColor = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(26.dp)
                ) {
                    IconButton(
                        onClick = onOpenAction,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = if (detailTab == PersonDetailTab.FACES) "Face options" else "Photo options",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            if (detailTab == PersonDetailTab.FACES &&
                !isSelected &&
                person.portraitUri == face.mediaUri &&
                person.portraitFaceIndex == face.faceIndex
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.58f),
                    contentColor = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(5.dp)
                ) {
                    Text(
                        text = "Cover",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeopleViewOptionsBottomSheet(
    gridColumns: Int,
    sortMode: PeopleSortMode,
    selectedCategory: String,
    hasPets: Boolean,
    onGridColumnsChange: (Int) -> Unit,
    onSortModeChange: (PeopleSortMode) -> Unit,
    onCategoryChange: (String) -> Unit,
    onOpenIndexStatus: () -> Unit,
    onDismiss: () -> Unit
) {
    var tempColumns by remember(gridColumns) { mutableIntStateOf(gridColumns.coerceIn(2, 5)) }
    var tempSortMode by remember(sortMode) { mutableStateOf(sortMode) }
    var tempCategory by remember(selectedCategory) { mutableStateOf(selectedCategory) }

    val applyAndDismiss = {
        onGridColumnsChange(tempColumns)
        onSortModeChange(tempSortMode)
        onCategoryChange(tempCategory)
        onDismiss()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = applyAndDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 1. Columns section (matching HomeViewOptionsBottomSheet)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Columns",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(16.dp))
                Icon(
                    imageVector = Icons.Default.GridView,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Slider(
                    value = tempColumns.toFloat(),
                    onValueChange = { tempColumns = it.roundToInt() },
                    valueRange = 2f..5f,
                    steps = 2,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .testTag("people_view_columns_slider"),
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                        activeTickColor = MaterialTheme.colorScheme.onPrimary,
                        inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
                Icon(
                    imageVector = Icons.Outlined.Apps,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$tempColumns",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // 2. Sort By section (matching HomeViewOptionsBottomSheet cards)
            Text(
                text = "Sort By",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            val sortOptions = listOf(
                Triple(PeopleSortMode.COUNT, "Most photos", Icons.Outlined.Photo),
                Triple(PeopleSortMode.NAME, "Name", Icons.Outlined.SortByAlpha),
                Triple(PeopleSortMode.RECENT, "Recent", Icons.Outlined.History)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sortOptions.forEach { (mode, label, icon) ->
                    val isSelected = tempSortMode == mode
                    Surface(
                        onClick = { tempSortMode = mode },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = if (isSelected) {
                            BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                        } else {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(74.dp)
                            .testTag("people_sort_card_${mode.name.lowercase(Locale.ROOT)}")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
            }

            if (hasPets) {
                Text(
                    text = "Filter",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val filterOptions = listOf(
                    "all" to "All",
                    "people" to "People",
                    "pets" to "Pets"
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    filterOptions.forEach { (key, label) ->
                        val isSelected = tempCategory == key
                        Surface(
                            onClick = { tempCategory = key },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = if (isSelected) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                            } else {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // 3. Indexing status action card
            Surface(
                onClick = {
                    onGridColumnsChange(tempColumns)
                    onSortModeChange(tempSortMode)
                    onCategoryChange(tempCategory)
                    onOpenIndexStatus()
                },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("people_view_options_indexing")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Face indexing",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 4. Reset to Default pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                PeopleMinimalPill(
                    label = "Reset to Default",
                    selected = false,
                    onClick = {
                        tempColumns = 3
                        tempSortMode = PeopleSortMode.COUNT
                        tempCategory = "all"
                    }
                )
            }
        }
    }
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
            softWrap = false,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                        items(candidates, key = { it.id }) { other ->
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
