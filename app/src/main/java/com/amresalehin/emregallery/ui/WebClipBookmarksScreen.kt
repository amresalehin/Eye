package com.amresalehin.emregallery.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.pkm.ClipHighlight
import com.amresalehin.emregallery.pkm.DuplicateClipPolicy
import com.amresalehin.emregallery.pkm.WebClipRecord
import com.amresalehin.emregallery.pkm.WebClipResult
import com.amresalehin.emregallery.pkm.WebClipperEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Omnivore + obsidian-readitlater + Karakeep grade Bookmarks & Read-It-Later hub:
 * - Unread Inbox / All / Highlights Feed / Pinned / Videos / Failed / Category / Archived / Trash triage
 * - Full-text article body search + clickable #tag filtering + List/Grid toggle
 * - Full-screen distraction-free Reader View with rich Markdown, TTS, typography & progress
 * - Offline image caching, rule engine, browser HTML import/export, highlights digest export, and bulk actions
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun WebClipBookmarksScreen(
    onBack: () -> Unit,
    onOpenBrowser: ((String) -> Unit)? = null,
    onClipsChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    var clips by remember { mutableStateOf<List<WebClipRecord>>(emptyList()) }
    var trashedClips by remember { mutableStateOf<List<WebClipRecord>>(emptyList()) }
    var allHighlights by remember { mutableStateOf<List<ClipHighlight>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    var sortOrder by remember { mutableStateOf("Newest") }
    var activeFilter by remember { mutableStateOf("All") }
    var activeTagFilter by remember { mutableStateOf<String?>(null) }
    var isListView by remember { mutableStateOf(true) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activeReaderClip by remember { mutableStateOf<WebClipRecord?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    var showSortSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showAddUrlDialog by remember { mutableStateOf(false) }
    var showAddRuleDialog by remember { mutableStateOf(false) }
    var showBulkTagDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showEmptyTrashConfirm by remember { mutableStateOf(false) }

    val isSelectionMode = selectedPaths.isNotEmpty()
    val isInTrashView = activeFilter == "Trash"
    val isInHighlightsView = activeFilter == "Highlights"
    val settings by WebClipperEngine.settingsFlow.collectAsState()
    var bookmarkPromptInput by remember(settings.aiEnrichmentPrompt) {
        mutableStateOf(settings.aiEnrichmentPrompt)
    }
    var bookmarkPromptSaveMessage by remember { mutableStateOf<String?>(null) }
    val clipsVersion by WebClipperEngine.clipsVersion.collectAsState()

    fun refreshClips() {
        scope.launch {
            val (loaded, trashed, highlights) = withContext(Dispatchers.IO) {
                Triple(
                    WebClipperEngine.listClips(context),
                    WebClipperEngine.listTrashedClips(context),
                    WebClipperEngine.listAllHighlights(context)
                )
            }
            clips = loaded
            trashedClips = trashed
            allHighlights = highlights
            onClipsChanged(loaded.size)
            if (activeFilter == "Trash" && trashed.isEmpty()) {
                activeFilter = "All"
            }
            activeReaderClip?.let { current ->
                activeReaderClip = (loaded + trashed).firstOrNull { it.file.absolutePath == current.file.absolutePath }
            }
        }
    }

    fun trashWithUndo(targets: List<WebClipRecord>) {
        if (targets.isEmpty()) return
        scope.launch {
            val movedFiles = withContext(Dispatchers.IO) {
                targets.mapNotNull { WebClipperEngine.moveToTrash(context, it) }
            }
            refreshClips()
            if (movedFiles.isEmpty()) return@launch
            snackbarHostState.currentSnackbarData?.dismiss()
            val label = if (movedFiles.size == 1) "Moved bookmark to Trash" else "Moved ${movedFiles.size} bookmarks to Trash"
            val result = snackbarHostState.showSnackbar(
                message = label,
                actionLabel = "Undo",
                withDismissAction = true,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                withContext(Dispatchers.IO) {
                    movedFiles.forEach { WebClipperEngine.restoreFromTrash(context, it) }
                }
                refreshClips()
            }
        }
    }

    val bookmarkImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                Toast.makeText(context, "Importing browser bookmarks…", Toast.LENGTH_SHORT).show()
                val result = withContext(Dispatchers.IO) {
                    val html = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (html.isBlank()) null
                    else WebClipperEngine.importNetscapeBookmarksHtml(context, html)
                }
                if (result != null) {
                    Toast.makeText(
                        context,
                        "Imported ${result.importedCount} bookmarks (${result.skippedDuplicates} duplicates skipped). Enriching in background.",
                        Toast.LENGTH_LONG
                    ).show()
                    refreshClips()
                } else {
                    Toast.makeText(context, "Could not read HTML bookmark file", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(clipsVersion) {
        WebClipperEngine.getSettings(context)
        refreshClips()
    }

    BackHandler(
        enabled = activeReaderClip != null || isSelectionMode || isSearchFocused ||
            searchQuery.isNotEmpty() || activeTagFilter != null || showSortSheet || showSettingsSheet
    ) {
        when {
            activeReaderClip != null -> {
                activeReaderClip = null
                refreshClips()
            }
            isSelectionMode -> selectedPaths = emptySet()
            activeTagFilter != null -> activeTagFilter = null
            isSearchFocused || searchQuery.isNotEmpty() -> {
                searchQuery = ""
                isSearchFocused = false
                focusManager.clearFocus()
                keyboardController?.hide()
            }
            showSortSheet -> showSortSheet = false
            showSettingsSheet -> showSettingsSheet = false
        }
    }

    val filterPills = remember(clips, trashedClips, allHighlights) {
        val activeClips = clips.filterNot { it.isArchived }
        val unreadCount = activeClips.count { !it.isRead }
        val pinnedCount = activeClips.count { it.isPinned }
        val videoCount = activeClips.count { it.isVideo }
        val failedCount = activeClips.count { it.clipStatus.equals("failed", ignoreCase = true) }
        val archivedCount = clips.count { it.isArchived }
        val categoryCounts = activeClips.groupingBy { it.category }.eachCount()
            .entries.sortedByDescending { it.value }

        buildList {
            add("All" to activeClips.size)
            if (unreadCount > 0) add("Unread" to unreadCount)
            if (allHighlights.isNotEmpty()) add("Highlights" to allHighlights.size)
            if (pinnedCount > 0) add("Pinned" to pinnedCount)
            if (videoCount > 0) add("Videos" to videoCount)
            if (failedCount > 0) add("Failed" to failedCount)
            categoryCounts.forEach { (cat, count) ->
                if (cat != "Videos") add(cat to count)
            }
            if (archivedCount > 0) add("Archived" to archivedCount)
            if (trashedClips.isNotEmpty()) add("Trash" to trashedClips.size)
        }
    }

    // Async full-text search across metadata + article bodies
    var displayedResults by remember { mutableStateOf<List<Pair<WebClipRecord, String?>>>(emptyList()) }
    LaunchedEffect(clips, trashedClips, searchQuery, sortOrder, activeFilter, activeTagFilter) {
        val baseScoped = when (activeFilter) {
            "All" -> clips.filterNot { it.isArchived }
            "Unread" -> clips.filter { !it.isRead && !it.isArchived }
            "Pinned" -> clips.filter { it.isPinned && !it.isArchived }
            "Videos" -> clips.filter { it.isVideo && !it.isArchived }
            "Failed" -> clips.filter { it.clipStatus.equals("failed", ignoreCase = true) && !it.isArchived }
            "Archived" -> clips.filter { it.isArchived }
            "Trash" -> trashedClips
            else -> clips.filter { it.category.equals(activeFilter, ignoreCase = true) && !it.isArchived }
        }
        val tagScoped = activeTagFilter?.let { tag ->
            baseScoped.filter { clip -> clip.tags.any { it.equals(tag, ignoreCase = true) } }
        } ?: baseScoped

        val matched = withContext(Dispatchers.IO) {
            WebClipperEngine.searchClipsFullText(tagScoped, searchQuery)
        }
        displayedResults = when (sortOrder) {
            "Oldest" -> matched.sortedWith(compareByDescending<Pair<WebClipRecord, String?>> { it.first.isPinned }.thenBy { it.first.createdMillis })
            "Unread First" -> matched.sortedWith(compareBy<Pair<WebClipRecord, String?>> { it.first.isRead }.thenByDescending { it.first.createdMillis })
            "Shortest Read" -> matched.sortedWith(compareBy<Pair<WebClipRecord, String?>> { it.first.readingMinutes }.thenByDescending { it.first.createdMillis })
            "Longest Read" -> matched.sortedWith(compareByDescending<Pair<WebClipRecord, String?>> { it.first.readingMinutes }.thenByDescending { it.first.createdMillis })
            "Title A–Z" -> matched.sortedWith(compareByDescending<Pair<WebClipRecord, String?>> { it.first.isPinned }.thenBy { it.first.title.lowercase() })
            else -> matched.sortedWith(compareByDescending<Pair<WebClipRecord, String?>> { it.first.isPinned }.thenByDescending { it.first.createdMillis })
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .testTag("inbox_bookmarks_screen")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Search / Multi-Select Capsule
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                if (isSelectionMode) {
                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        tonalElevation = 6.dp,
                        shadowElevation = 8.dp,
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { selectedPaths = emptySet() }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Cancel selection")
                            }
                            Text(
                                text = "${selectedPaths.size} selected",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            if (isInTrashView) {
                                IconButton(
                                    onClick = {
                                        val targets = trashedClips.filter { it.file.absolutePath in selectedPaths }
                                        selectedPaths = emptySet()
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                targets.forEach { WebClipperEngine.restoreFromTrash(context, it.file) }
                                            }
                                            Toast.makeText(context, "Restored ${targets.size} bookmark(s)", Toast.LENGTH_SHORT).show()
                                            refreshClips()
                                        }
                                    }
                                ) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = "Restore selected bookmarks")
                                }
                                IconButton(onClick = { showDeleteConfirm = true }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete selected permanently",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = {
                                        val targets = clips.filter { it.file.absolutePath in selectedPaths }
                                        val markAsRead = targets.any { !it.isRead }
                                        selectedPaths = emptySet()
                                        scope.launch(Dispatchers.IO) {
                                            WebClipperEngine.bulkMarkRead(context, targets.map { it.file }, markAsRead)
                                        }
                                        Toast.makeText(
                                            context,
                                            if (markAsRead) "Marked ${targets.size} as read" else "Marked ${targets.size} as unread",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                ) {
                                    Icon(Icons.Filled.CheckBox, contentDescription = "Mark read/unread")
                                }
                                IconButton(onClick = { showBulkTagDialog = true }) {
                                    Icon(Icons.Filled.LocalOffer, contentDescription = "Bulk add tags")
                                }
                                IconButton(
                                    onClick = {
                                        val targets = clips.filter { it.file.absolutePath in selectedPaths }
                                        selectedPaths = emptySet()
                                        scope.launch(Dispatchers.IO) {
                                            targets.forEach { WebClipperEngine.toggleArchive(context, it.file) }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Outlined.Archive, contentDescription = "Toggle archive")
                                }
                                IconButton(
                                    onClick = {
                                        val targets = clips.filter { it.file.absolutePath in selectedPaths }
                                        selectedPaths = emptySet()
                                        trashWithUndo(targets)
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Move selected bookmarks to Trash",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("bookmarks_search_pill")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    if (isSearchFocused || searchQuery.isNotEmpty()) {
                                        searchQuery = ""
                                        isSearchFocused = false
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                    } else {
                                        onBack()
                                    }
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = "Back",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Full-text search articles, tags…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { isSearchFocused = it.isFocused }
                                        .testTag("bookmarks_search_input")
                                )
                            }

                            if (isSearchFocused || searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { isListView = !isListView },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isListView) Icons.Filled.GridView else Icons.Filled.ViewAgenda,
                                        contentDescription = if (isListView) "Switch to grid view" else "Switch to list view",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { showAddUrlDialog = true },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("bookmarks_add_url_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Add,
                                        contentDescription = "Add URL bookmark",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { showSortSheet = true },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Tune,
                                        contentDescription = "Sort bookmarks",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { showSettingsSheet = true },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("bookmarks_settings_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Settings,
                                        contentDescription = "Web clipper settings",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Triage & Category Filter Pills
            if (clips.isNotEmpty() || trashedClips.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    filterPills.forEach { (label, count) ->
                        val selected = activeFilter == label
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier
                                .height(32.dp)
                                .clip(CircleShape)
                                .clickable { activeFilter = label }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "$count",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.75f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Active #tag filter chip
            activeTagFilter?.let { tag ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { activeTagFilter = null }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Tag: #$tag",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Clear tag filter",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            // Failed clips retry banner
            if (activeFilter == "Failed" && displayedResults.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${displayedResults.size} clip(s) failed to fetch.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val queued = withContext(Dispatchers.IO) { WebClipperEngine.retryFailedClips(context) }
                                    Toast.makeText(context, "Retrying $queued clip(s) in background…", Toast.LENGTH_SHORT).show()
                                    refreshClips()
                                }
                            }
                        ) {
                            Text("Retry All")
                        }
                    }
                }
            }

            if (isInTrashView && trashedClips.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Trashed clips auto-delete after 90 days.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showEmptyTrashConfirm = true }) {
                            Text("Empty Trash", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            // Highlights Feed View (Omnivore / Readwise style)
            if (isInHighlightsView) {
                val filteredHighlights = remember(allHighlights, searchQuery) {
                    val q = searchQuery.trim().lowercase()
                    if (q.isEmpty()) allHighlights
                    else allHighlights.filter { h ->
                        "${h.text} ${h.note.orEmpty()} ${h.clipTitle} ${h.clipDomain}".lowercase().contains(q)
                    }
                }
                if (filteredHighlights.isEmpty()) {
                    EmptyBookmarksPlaceholder(
                        title = "No highlights yet",
                        subtitle = "Open any article and tap Highlight to save color-coded quotes and margin notes."
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(filteredHighlights) { hl ->
                            HighlightFeedCard(
                                highlight = hl,
                                onClick = {
                                    val target = hl.clipFile?.let { f ->
                                        clips.firstOrNull { it.file.absolutePath == f.absolutePath }
                                    }
                                    if (target != null) activeReaderClip = target
                                }
                            )
                        }
                    }
                }
            } else if (displayedResults.isEmpty()) {
                EmptyBookmarksPlaceholder(
                    title = if (searchQuery.isBlank()) "No bookmarks yet" else "No matching bookmarks",
                    subtitle = "Tap + to clip a URL, share any link or quote to Clip to Vault, or import browser bookmarks in Settings."
                )
            } else if (isListView) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("bookmarks_grid")
                ) {
                    items(displayedResults, key = { it.first.file.absolutePath }) { (clip, matchSnippet) ->
                        val isSelected = clip.file.absolutePath in selectedPaths
                        WebClipBookmarkListRow(
                            clip = clip,
                            matchSnippet = matchSnippet,
                            isSelected = isSelected,
                            onTagClick = { tag -> activeTagFilter = tag },
                            onClick = {
                                if (isSelectionMode) {
                                    selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                    else selectedPaths + clip.file.absolutePath
                                } else {
                                    activeReaderClip = clip
                                }
                            },
                            onLongClick = {
                                selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                else selectedPaths + clip.file.absolutePath
                            }
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("bookmarks_grid")
                ) {
                    items(displayedResults, key = { it.first.file.absolutePath }) { (clip, matchSnippet) ->
                        val isSelected = clip.file.absolutePath in selectedPaths
                        WebClipBookmarkCard(
                            clip = clip,
                            matchSnippet = matchSnippet,
                            isSelected = isSelected,
                            onTagClick = { tag -> activeTagFilter = tag },
                            onClick = {
                                if (isSelectionMode) {
                                    selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                    else selectedPaths + clip.file.absolutePath
                                } else {
                                    activeReaderClip = clip
                                }
                            },
                            onLongClick = {
                                selectedPaths = if (isSelected) selectedPaths - clip.file.absolutePath
                                else selectedPaths + clip.file.absolutePath
                            }
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )

        // Full-Screen Omnivore-Grade Reader Overlay
        activeReaderClip?.let { clip ->
            val clipIsTrashed = trashedClips.any { it.file.absolutePath == clip.file.absolutePath }
            WebClipReaderOverlay(
                clip = clip,
                isTrashed = clipIsTrashed,
                onDismiss = {
                    activeReaderClip = null
                    refreshClips()
                },
                onOpenBrowser = onOpenBrowser,
                onTagClick = { tag ->
                    activeTagFilter = tag
                    if (activeFilter == "Highlights") activeFilter = "All"
                },
                onUpdated = { refreshClips() },
                onMoveToTrash = { target ->
                    activeReaderClip = null
                    trashWithUndo(listOf(target))
                },
                onRestoreFromTrash = { target ->
                    activeReaderClip = null
                    scope.launch {
                        withContext(Dispatchers.IO) { WebClipperEngine.restoreFromTrash(context, target.file) }
                        Toast.makeText(context, "Bookmark restored", Toast.LENGTH_SHORT).show()
                        refreshClips()
                    }
                },
                onDeleteForever = { target ->
                    activeReaderClip = null
                    scope.launch {
                        withContext(Dispatchers.IO) { WebClipperEngine.deleteClip(context, target) }
                        Toast.makeText(context, "Deleted permanently", Toast.LENGTH_SHORT).show()
                        refreshClips()
                    }
                }
            )
        }
    }

    // Quick-Add URL Dialog
    if (showAddUrlDialog) {
        val clipboardCandidate = remember {
            clipboard.getText()?.text?.trim()?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }.orEmpty()
        }
        var urlInput by remember { mutableStateOf(clipboardCandidate) }
        AlertDialog(
            onDismissRequest = { showAddUrlDialog = false },
            title = { Text("Add Bookmark") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Paste any article, Reddit thread, GitHub repo, YouTube video, or PDF link to extract into Markdown.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        placeholder = { Text("https://…") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = urlInput.trim().startsWith("http", ignoreCase = true),
                    onClick = {
                        val target = urlInput.trim()
                        showAddUrlDialog = false
                        scope.launch {
                            val res = WebClipperEngine.enqueueDurableUrlClip(context, target)
                            val msg = when (res) {
                                is WebClipResult.Saved -> if (res.updatedExisting) "Refreshing bookmark…" else "Saved! Enriching in background…"
                                is WebClipResult.DuplicateSkipped -> "Already bookmarked: ${res.existing.title}"
                                is WebClipResult.Failed -> "Clip failed: ${res.message}"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            refreshClips()
                        }
                    }
                ) { Text("Clip") }
            },
            dismissButton = {
                TextButton(onClick = { showAddUrlDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Bulk Add Tags Dialog
    if (showBulkTagDialog) {
        var bulkTagsInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBulkTagDialog = false },
            title = { Text("Add Tags to ${selectedPaths.size} Bookmarks") },
            text = {
                OutlinedTextField(
                    value = bulkTagsInput,
                    onValueChange = { bulkTagsInput = it },
                    singleLine = true,
                    label = { Text("Tags (comma-separated)") },
                    placeholder = { Text("reading, deep-dive") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = bulkTagsInput.isNotBlank(),
                    onClick = {
                        val tags = bulkTagsInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val targets = clips.filter { it.file.absolutePath in selectedPaths }.map { it.file }
                        showBulkTagDialog = false
                        selectedPaths = emptySet()
                        scope.launch(Dispatchers.IO) {
                            WebClipperEngine.bulkAddTags(context, targets, tags)
                        }
                        Toast.makeText(context, "Tagged ${targets.size} bookmark(s)", Toast.LENGTH_SHORT).show()
                    }
                ) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showBulkTagDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Sort Sheet
    if (showSortSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSortSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Sort bookmarks",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                listOf("Newest", "Oldest", "Unread First", "Shortest Read", "Longest Read", "Title A–Z").forEach { option ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (sortOrder == option) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
                        onClick = {
                            sortOrder = option
                            showSortSheet = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = option,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f)
                            )
                            if (sortOrder == option) {
                                Icon(Icons.Outlined.Check, contentDescription = null)
                            }
                        }
                    }
                }
            }
        }
    }

    // Power-User Web Clipper Settings Sheet
    if (showSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSettingsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Web Clipper Settings",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )

                // 1. Duplicate URL Policy
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Duplicate URLs",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    DuplicateClipPolicy.entries.forEach { policy ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            onClick = {
                                WebClipperEngine.updateSettings(context) { it.copy(duplicatePolicy = policy) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = settings.duplicatePolicy == policy,
                                    onClick = {
                                        WebClipperEngine.updateSettings(context) { it.copy(duplicatePolicy = policy) }
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = policy.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = policy.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                // 2. Offline & Reading Workflow Toggles
                SettingsToggleRow(
                    title = "Cache images offline",
                    subtitle = "Saves cover & inline article images locally in EmreVault/clips/assets/",
                    checked = settings.downloadImagesOffline,
                    onCheckedChange = { enabled ->
                        WebClipperEngine.updateSettings(context) { it.copy(downloadImagesOffline = enabled) }
                    }
                )
                SettingsToggleRow(
                    title = "Auto-archive when read",
                    subtitle = "Automatically moves finished articles out of your Unread inbox",
                    checked = settings.autoArchiveOnRead,
                    onCheckedChange = { enabled ->
                        WebClipperEngine.updateSettings(context) { it.copy(autoArchiveOnRead = enabled) }
                    }
                )
                SettingsToggleRow(
                    title = "Save offline archive (.mht)",
                    subtitle = "Saves a full WebView .mht snapshot alongside Markdown for both browser and background clips",
                    checked = settings.saveOfflineArchive,
                    onCheckedChange = { enabled ->
                        WebClipperEngine.updateSettings(context) { it.copy(saveOfflineArchive = enabled) }
                    }
                )
                SettingsToggleRow(
                    title = "Auto AI summary, category & tags",
                    subtitle = "Runs in the background when an LLM is configured in AI Settings",
                    checked = settings.autoAiEnrichment,
                    onCheckedChange = { enabled ->
                        WebClipperEngine.updateSettings(context) { it.copy(autoAiEnrichment = enabled) }
                    }
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Bookmark Enhancement Prompt",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Customize the instructions used to generate each bookmark summary, category, and tags.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = bookmarkPromptInput,
                        onValueChange = {
                            bookmarkPromptInput = it
                            bookmarkPromptSaveMessage = null
                        },
                        label = { Text("AI enhancement prompt") },
                        supportingText = {
                            Text("Placeholders: {{title}}, {{content}}, {{categories}}")
                        },
                        minLines = 5,
                        maxLines = 12,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bookmark_ai_enrichment_prompt_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(
                            onClick = {
                                keyboardController?.hide()
                                WebClipperEngine.updateSettings(context) {
                                    it.copy(aiEnrichmentPrompt = com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT)
                                }
                                bookmarkPromptInput = com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                                bookmarkPromptSaveMessage = "Default restored"
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("bookmark_ai_enrichment_prompt_reset")
                        ) { Text("Reset to Default") }
                        Button(
                            onClick = {
                                keyboardController?.hide()
                                val saved = bookmarkPromptInput.trim().ifBlank {
                                    com.amresalehin.emregallery.pkm.DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT
                                }
                                WebClipperEngine.updateSettings(context) {
                                    it.copy(aiEnrichmentPrompt = saved)
                                }
                                bookmarkPromptInput = saved
                                bookmarkPromptSaveMessage = "Saved"
                            },
                            enabled = bookmarkPromptInput.trim() != settings.aiEnrichmentPrompt.trim(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("bookmark_ai_enrichment_prompt_save")
                        ) { Text("Save") }
                    }
                    bookmarkPromptSaveMessage?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("bookmark_ai_enrichment_prompt_feedback")
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                // 3. Auto-Tagging & Category Rules
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Auto-Rules (${settings.rules.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showAddRuleDialog = true }) { Text("+ Add rule") }
                    }
                    settings.rules.forEach { rule ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "URL contains \"${rule.urlContains}\"",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    val actions = buildList {
                                        rule.setCategory?.let { add("Category: $it") }
                                        if (rule.addTags.isNotEmpty()) add(rule.addTags.joinToString(" ") { "#$it" })
                                        if (rule.autoPin) add("Pin")
                                    }.joinToString(" • ")
                                    if (actions.isNotBlank()) {
                                        Text(
                                            text = actions,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { WebClipperEngine.deleteRule(context, rule.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Delete,
                                        contentDescription = "Delete rule",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                // 4. Library Tools
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Library Tools",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    LibraryToolCard(
                        title = "Import Browser Bookmarks (.html)",
                        subtitle = "Chrome, Firefox, Safari, Pocket, or Raindrop HTML export",
                        onClick = {
                            showSettingsSheet = false
                            bookmarkImportLauncher.launch(arrayOf("text/html", "application/xhtml+xml", "*/*"))
                        }
                    )
                    LibraryToolCard(
                        title = "Export All Highlights (.md)",
                        subtitle = "Compile all color highlights & notes into an Obsidian-ready Vault note",
                        onClick = {
                            scope.launch {
                                val file = WebClipperEngine.exportHighlightsMarkdown(context)
                                Toast.makeText(context, "Saved ${file.name} in notes/", Toast.LENGTH_LONG).show()
                            }
                        }
                    )
                    LibraryToolCard(
                        title = "Tidy Up Tags",
                        subtitle = "Normalize casing & merge near-duplicate singular/plural tags",
                        onClick = {
                            scope.launch {
                                val res = WebClipperEngine.tidyUpTags(context)
                                Toast.makeText(
                                    context,
                                    "Tidied ${res.mergedTagCount} duplicate tag(s) across ${res.updatedClipCount} clip(s)",
                                    Toast.LENGTH_SHORT
                                ).show()
                                refreshClips()
                            }
                        }
                    )
                    LibraryToolCard(
                        title = "Export Bookmarks (.html)",
                        subtitle = "Save a standard Netscape HTML bookmark file in EmreVault/clips/",
                        onClick = {
                            scope.launch {
                                val file = WebClipperEngine.exportNetscapeBookmarksHtml(context)
                                Toast.makeText(context, "Exported to ${file.name}", Toast.LENGTH_LONG).show()
                            }
                        }
                    )
                }
            }
        }
    }

    if (showAddRuleDialog) {
        var urlPattern by remember { mutableStateOf("") }
        var tagsText by remember { mutableStateOf("") }
        var categoryText by remember { mutableStateOf("") }
        var autoPin by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showAddRuleDialog = false },
            title = { Text("Add Auto-Rule") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = urlPattern,
                        onValueChange = { urlPattern = it },
                        singleLine = true,
                        label = { Text("IF URL contains") },
                        placeholder = { Text("e.g. substack.com") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tagsText,
                        onValueChange = { tagsText = it },
                        singleLine = true,
                        label = { Text("Add tags (comma-separated)") },
                        placeholder = { Text("newsletter, reading") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = categoryText,
                        onValueChange = { categoryText = it },
                        singleLine = true,
                        label = { Text("Set category (optional)") },
                        placeholder = { Text("Articles, Research, Dev & Tech…") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = autoPin, onCheckedChange = { autoPin = it })
                        Text("Pin matching bookmarks automatically", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = urlPattern.trim().isNotEmpty(),
                    onClick = {
                        val tags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        WebClipperEngine.addRule(
                            context = context,
                            urlContains = urlPattern,
                            tags = tags,
                            category = categoryText.trim().ifEmpty { null },
                            autoPin = autoPin
                        )
                        showAddRuleDialog = false
                    }
                ) { Text("Save Rule") }
            },
            dismissButton = {
                TextButton(onClick = { showAddRuleDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete permanently?") },
            text = { Text("Permanently remove ${selectedPaths.size} trashed bookmark(s) from your Vault? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toDelete = trashedClips.filter { it.file.absolutePath in selectedPaths }
                        showDeleteConfirm = false
                        selectedPaths = emptySet()
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                toDelete.forEach { WebClipperEngine.deleteClip(context, it) }
                            }
                            refreshClips()
                        }
                    }
                ) { Text("Delete Forever", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showEmptyTrashConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashConfirm = false },
            title = { Text("Empty Trash?") },
            text = { Text("Permanently delete all ${trashedClips.size} trashed bookmark(s)? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmptyTrashConfirm = false
                        scope.launch {
                            val removed = withContext(Dispatchers.IO) { WebClipperEngine.emptyTrash(context) }
                            Toast.makeText(context, "Permanently removed $removed bookmark(s)", Toast.LENGTH_SHORT).show()
                            refreshClips()
                        }
                    }
                ) { Text("Empty Trash", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun LibraryToolCard(title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EmptyBookmarksPlaceholder(title: String, subtitle: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Language,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HighlightFeedCard(highlight: ClipHighlight, onClick: () -> Unit) {
    val accent = when (highlight.color.lowercase()) {
        "green" -> Color(0xFF10B981)
        "blue" -> Color(0xFF3B82F6)
        "pink" -> Color(0xFFEC4899)
        else -> Color(0xFFF59E0B)
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        onClick = onClick,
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
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = "${highlight.clipTitle} • ${highlight.clipDomain}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = highlight.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!highlight.note.isNullOrBlank()) {
                Text(
                    text = "Note: ${highlight.note}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WebClipBookmarkListRow(
    clip: WebClipRecord,
    matchSnippet: String?,
    isSelected: Boolean,
    onTagClick: (String) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val thumbModel: Any? = clip.thumbnailUrl?.let { if (it.startsWith("/")) File(it) else it }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!clip.isRead) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                        if (clip.clipStatus.equals("failed", ignoreCase = true)) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = "Fetch failed",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = "${clip.domain} • ${clip.readingMinutes}m • ${clip.category}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (clip.highlightsCount > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Notes,
                                    contentDescription = "Highlights",
                                    tint = Color(0xFFF59E0B),
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "${clip.highlightsCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (clip.isPinned) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = "Pinned",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }

                    Text(
                        text = clip.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (clip.isRead) FontWeight.Medium else FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    val previewText = matchSnippet ?: clip.summary
                    if (!previewText.isNullOrBlank()) {
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (matchSnippet != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (clip.tags.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            clip.tags.take(3).forEach { tag ->
                                Text(
                                    text = "#$tag",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                    modifier = Modifier.clickable { onTagClick(tag) }
                                )
                            }
                        }
                    }
                }

                if (thumbModel != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context).data(thumbModel).crossfade(true).build(),
                        contentDescription = clip.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }
            }

            if (clip.readingProgress > 0.03f && !clip.isRead) {
                LinearProgressIndicator(
                    progress = { clip.readingProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WebClipBookmarkCard(
    clip: WebClipRecord,
    matchSnippet: String?,
    isSelected: Boolean,
    onTagClick: (String) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val thumbModel: Any? = clip.thumbnailUrl?.let { if (it.startsWith("/")) File(it) else it }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.45f)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                if (thumbModel != null) {
                    AsyncImage(
                        model = ImageRequest.Builder(context).data(thumbModel).crossfade(true).build(),
                        contentDescription = clip.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (clip.isVideo) Icons.Outlined.PlayArrow else Icons.Default.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.size(30.dp)
                    )
                }

                // Category badge top-left
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = clip.category,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                // Status badges top-right
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (!clip.isRead) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                    if (clip.isPinned) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.9f)) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = "Pinned",
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(12.dp)
                            )
                        }
                    }
                    if (clip.highlightsCount > 0) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                            Text(
                                text = "✎${clip.highlightsCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (clip.archivePath != null) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                            Text(
                                text = "MHT",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            if (clip.readingProgress > 0.03f && !clip.isRead) {
                LinearProgressIndicator(
                    progress = { clip.readingProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "${clip.domain} • ${clip.readingMinutes}m",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = clip.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (clip.isRead) FontWeight.Medium else FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val preview = matchSnippet ?: clip.summary
                if (!preview.isNullOrBlank()) {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (matchSnippet != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (clip.tags.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        clip.tags.take(3).forEach { tag ->
                            Text(
                                text = "#$tag",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { onTagClick(tag) }
                            )
                        }
                    }
                }
            }
        }
    }
}
