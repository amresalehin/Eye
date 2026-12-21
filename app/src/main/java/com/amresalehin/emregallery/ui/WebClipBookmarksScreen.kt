package com.amresalehin.emregallery.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Language
import com.amresalehin.emregallery.pkm.WaybackLookupResult
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.AskEmreIntent
import com.amresalehin.emregallery.pkm.DuplicateClipPolicy
import com.amresalehin.emregallery.pkm.WebClipRecord
import com.amresalehin.emregallery.pkm.WebClipResult
import com.amresalehin.emregallery.pkm.WebClipperEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Cloned from the Inbox Saved Library screen and upgraded into a full TidyLink + Karakeep
 * style Bookmarks & Web Clipper hub: category/pin/video filters, quick-add URL, in-app
 * distraction-free Reader View with highlights & Ask Emre handoff, rule engine,
 * browser HTML bookmark import/export, and tag tidy-up.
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
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }
    var sortOrder by remember { mutableStateOf("Newest") }
    var activeFilter by remember { mutableStateOf("All") }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var activeReaderClip by remember { mutableStateOf<WebClipRecord?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    var showSortSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showAddUrlDialog by remember { mutableStateOf(false) }
    var showAddRuleDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showEmptyTrashConfirm by remember { mutableStateOf(false) }

    val isSelectionMode = selectedPaths.isNotEmpty()
    val isInTrashView = activeFilter == "Trash"
    val settings by WebClipperEngine.settingsFlow.collectAsState()
    var bookmarkPromptInput by remember(settings.aiEnrichmentPrompt) {
        mutableStateOf(settings.aiEnrichmentPrompt)
    }
    var bookmarkPromptSaveMessage by remember { mutableStateOf<String?>(null) }
    val clipsVersion by WebClipperEngine.clipsVersion.collectAsState()

    fun refreshClips() {
        scope.launch {
            val (loaded, trashed) = withContext(Dispatchers.IO) {
                WebClipperEngine.listClips(context) to WebClipperEngine.listTrashedClips(context)
            }
            clips = loaded
            trashedClips = trashed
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
            searchQuery.isNotEmpty() || showSortSheet || showSettingsSheet
    ) {
        when {
            activeReaderClip != null -> activeReaderClip = null
            isSelectionMode -> selectedPaths = emptySet()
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

    val filterPills = remember(clips) {
        val activeClips = clips.filterNot { it.isArchived }
        val pinnedCount = activeClips.count { it.isPinned }
        val videoCount = activeClips.count { it.isVideo }
        val archivedCount = clips.count { it.isArchived }
        val categoryCounts = activeClips.groupingBy { it.category }.eachCount()
            .entries.sortedByDescending { it.value }

        buildList {
            add("All" to activeClips.size)
            if (pinnedCount > 0) add("Pinned" to pinnedCount)
            if (videoCount > 0) add("Videos" to videoCount)
            categoryCounts.forEach { (cat, count) ->
                if (cat != "Videos") add(cat to count)
            }
            if (archivedCount > 0) add("Archived" to archivedCount)
            if (trashedClips.isNotEmpty()) add("Trash" to trashedClips.size)
        }
    }

    val filteredClips = remember(clips, trashedClips, searchQuery, sortOrder, activeFilter) {
        val scoped = when (activeFilter) {
            "All" -> clips.filterNot { it.isArchived }
            "Pinned" -> clips.filter { it.isPinned && !it.isArchived }
            "Videos" -> clips.filter { it.isVideo && !it.isArchived }
            "Archived" -> clips.filter { it.isArchived }
            "Trash" -> trashedClips
            else -> clips.filter { it.category.equals(activeFilter, ignoreCase = true) && !it.isArchived }
        }
        val q = searchQuery.trim().lowercase()
        val matched = if (q.isEmpty()) {
            scoped
        } else {
            val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
            scoped.filter { c ->
                val haystack = "${c.title} ${c.domain} ${c.url.orEmpty()} ${c.summary.orEmpty()} ${c.category} ${c.tags.joinToString(" ")}".lowercase()
                tokens.all { haystack.contains(it) }
            }
        }
        when (sortOrder) {
            "Oldest" -> matched.sortedWith(compareByDescending<WebClipRecord> { it.isPinned }.thenBy { it.createdMillis })
            "Title A–Z" -> matched.sortedWith(compareByDescending<WebClipRecord> { it.isPinned }.thenBy { it.title.lowercase() })
            else -> matched.sortedWith(compareByDescending<WebClipRecord> { it.isPinned }.thenByDescending { it.createdMillis })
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
        // Unified search bar capsule cloned from Saved screen + Quick-Add & Settings actions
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
                                    text = "Search bookmarks, tags, categories…",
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
                                onClick = { showAddUrlDialog = true },
                                modifier = Modifier
                                    .size(36.dp)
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
                                modifier = Modifier.size(36.dp)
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
                                    .size(36.dp)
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

        // Category & Status Filter Pills (TidyLink / Karakeep style)
        if (clips.isNotEmpty()) {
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

        if (filteredClips.isEmpty()) {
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
                        text = if (searchQuery.isBlank()) "No bookmarks yet" else "No matching bookmarks",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Tap + to clip a URL, share any link to Clip to Vault, or import browser bookmarks in Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                items(filteredClips, key = { it.file.absolutePath }) { clip ->
                    val isSelected = clip.file.absolutePath in selectedPaths
                    WebClipBookmarkCard(
                        clip = clip,
                        isSelected = isSelected,
                        onClick = {
                            if (isSelectionMode) {
                                selectedPaths = if (isSelected) {
                                    selectedPaths - clip.file.absolutePath
                                } else {
                                    selectedPaths + clip.file.absolutePath
                                }
                            } else {
                                activeReaderClip = clip
                            }
                        },
                        onLongClick = {
                            selectedPaths = if (isSelected) {
                                selectedPaths - clip.file.absolutePath
                            } else {
                                selectedPaths + clip.file.absolutePath
                            }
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
    }

    // In-App Distraction-Free Reader View + Highlights + Ask Emre + Wayback + GitHub
    activeReaderClip?.let { clip ->
        val clipIsTrashed = trashedClips.any { it.file.absolutePath == clip.file.absolutePath }
        WebClipReaderSheet(
            clip = clip,
            isTrashed = clipIsTrashed,
            onDismiss = { activeReaderClip = null },
            onOpenBrowser = onOpenBrowser,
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
                        text = "Paste a web link to scrape, summarize, and save as Markdown in your Vault.",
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
                ) {
                    Text("Clip")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddUrlDialog = false }) { Text("Cancel") }
            }
        )
    }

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
                listOf("Newest", "Oldest", "Title A–Z").forEach { option ->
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

                // 2. AI & Offline Archiving Toggles
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Auto AI summary, category & tags",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Runs in the background when an LLM is configured in AI Settings",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.autoAiEnrichment,
                        onCheckedChange = { enabled ->
                            WebClipperEngine.updateSettings(context) { it.copy(autoAiEnrichment = enabled) }
                        }
                    )
                }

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
                        ) {
                            Text("Reset to Default")
                        }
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
                        ) {
                            Text("Save")
                        }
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Save offline archive (.mht)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Saves a full WebView snapshot alongside Markdown to protect against link rot",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.saveOfflineArchive,
                        onCheckedChange = { enabled ->
                            WebClipperEngine.updateSettings(context) { it.copy(saveOfflineArchive = enabled) }
                        }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                // 3. Auto-Tagging & Category Rules (Karakeep style)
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
                        TextButton(onClick = { showAddRuleDialog = true }) {
                            Text("+ Add rule")
                        }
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

                // 4. Library Tools (Import / Tidy Tags / Export)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Library Tools",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        onClick = {
                            showSettingsSheet = false
                            bookmarkImportLauncher.launch(arrayOf("text/html", "application/xhtml+xml", "*/*"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Text("Import Browser Bookmarks (.html)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text("Chrome, Firefox, Safari, Pocket, or Raindrop HTML export", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Text("Tidy Up Tags", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text("Normalize casing & merge near-duplicate singular/plural tags", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        onClick = {
                            scope.launch {
                                val file = WebClipperEngine.exportNetscapeBookmarksHtml(context)
                                Toast.makeText(context, "Exported to ${file.name}", Toast.LENGTH_LONG).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Text("Export Bookmarks (.html)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text("Save a standard Netscape HTML bookmark file in EmreVault/clips/", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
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
                ) {
                    Text("Save Rule")
                }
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
                ) {
                    Text("Delete Forever", color = MaterialTheme.colorScheme.error)
                }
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
                ) {
                    Text("Empty Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WebClipReaderSheet(
    clip: WebClipRecord,
    isTrashed: Boolean = false,
    onDismiss: () -> Unit,
    onOpenBrowser: ((String) -> Unit)?,
    onUpdated: () -> Unit,
    onMoveToTrash: (WebClipRecord) -> Unit = {},
    onRestoreFromTrash: (WebClipRecord) -> Unit = {},
    onDeleteForever: (WebClipRecord) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bodyMarkdown by remember(clip.file.absolutePath) { mutableStateOf("") }
    var isRefreshing by remember { mutableStateOf(false) }
    var isCheckingWayback by remember { mutableStateOf(false) }
    var waybackResult by remember { mutableStateOf<WaybackLookupResult?>(null) }
    var isEnrichingGitHub by remember { mutableStateOf(false) }
    val isGitHubRepo = remember(clip.url) { WebClipperEngine.extractGitHubRepoSlug(clip.url) != null }
    var showHighlightDialog by remember { mutableStateOf(false) }
    var showEditTagsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(clip.file.absolutePath, clip.sizeBytes) {
        bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!clip.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context).data(clip.thumbnailUrl).crossfade(true).build(),
                    contentDescription = clip.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(RoundedCornerShape(16.dp))
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${clip.domain} • ${clip.category} • ${clip.readingMinutes} min read",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = clip.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (!clip.author.isNullOrBlank()) {
                Text(
                    text = "By ${clip.author}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Action strip: Ask Emre, Pin, Highlight, Tags, Refresh, Browser, Archive
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReaderActionPill(
                    label = "Ask Emre",
                    icon = Icons.Outlined.AutoAwesome,
                    emphasized = true,
                    onClick = {
                        runCatching {
                            val fileUri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                clip.file
                            )
                            context.startActivity(
                                AskEmreIntent.create(
                                    context = context,
                                    initialPrompt = "Summarize key takeaways from \"${clip.title}\"",
                                    attachmentUris = listOf(fileUri)
                                )
                            )
                            onDismiss()
                        }.onFailure {
                            Toast.makeText(context, "Could not launch Ask Emre", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                ReaderActionPill(
                    label = if (clip.isPinned) "Pinned" else "Pin",
                    icon = Icons.Default.Favorite,
                    onClick = {
                        scope.launch(Dispatchers.IO) { WebClipperEngine.togglePin(context, clip.file) }
                        onUpdated()
                    }
                )
                ReaderActionPill(
                    label = "Highlight",
                    icon = Icons.Outlined.Edit,
                    onClick = { showHighlightDialog = true }
                )
                ReaderActionPill(
                    label = "Tags",
                    icon = Icons.Outlined.Tune,
                    onClick = { showEditTagsDialog = true }
                )
                if (!clip.url.isNullOrBlank()) {
                    ReaderActionPill(
                        label = if (isRefreshing) "Refreshing…" else "Refresh",
                        icon = Icons.Outlined.Refresh,
                        onClick = {
                            if (!isRefreshing) {
                                isRefreshing = true
                                scope.launch {
                                    WebClipperEngine.clipUrl(
                                        context = context,
                                        url = clip.url,
                                        fallbackTitle = clip.title,
                                        existingFileOverride = clip.file,
                                        forceRefresh = true
                                    )
                                    isRefreshing = false
                                    bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
                                    Toast.makeText(context, "Bookmark refreshed", Toast.LENGTH_SHORT).show()
                                    onUpdated()
                                }
                            }
                        }
                    )
                    ReaderActionPill(
                        label = if (clip.isVideo) "Watch" else "Open",
                        icon = if (clip.isVideo) Icons.Outlined.PlayArrow else Icons.AutoMirrored.Filled.OpenInNew,
                        onClick = {
                            if (onOpenBrowser != null) {
                                onOpenBrowser(clip.url)
                                onDismiss()
                            }
                        }
                    )
                }
                clip.archivePath?.let { archivePath ->
                    ReaderActionPill(
                        label = "Offline MHT",
                        icon = Icons.Outlined.Archive,
                        onClick = {
                            runCatching {
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    File(archivePath)
                                )
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "multipart/related")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(intent)
                            }.onFailure {
                                Toast.makeText(context, "Archive saved at $archivePath", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
                if (!clip.url.isNullOrBlank()) {
                    ReaderActionPill(
                        label = if (isCheckingWayback) "Checking…" else "Wayback",
                        icon = Icons.Filled.Language,
                        onClick = {
                            if (!isCheckingWayback) {
                                isCheckingWayback = true
                                scope.launch {
                                    waybackResult = WebClipperEngine.lookupWaybackSnapshot(clip.url)
                                    isCheckingWayback = false
                                }
                            }
                        }
                    )
                }
                if (isGitHubRepo && !isTrashed) {
                    ReaderActionPill(
                        label = if (isEnrichingGitHub) "Fetching…" else "GitHub Info",
                        icon = Icons.Filled.Code,
                        onClick = {
                            if (!isEnrichingGitHub) {
                                isEnrichingGitHub = true
                                scope.launch {
                                    val meta = WebClipperEngine.enrichGitHubRepoClip(context, clip)
                                    isEnrichingGitHub = false
                                    if (meta != null) {
                                        Toast.makeText(
                                            context,
                                            "Updated: ★ ${meta.stars}${meta.language?.let { " • $it" }.orEmpty()}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        onUpdated()
                                    } else {
                                        Toast.makeText(context, "Could not fetch GitHub repo info", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    )
                }
                if (isTrashed) {
                    ReaderActionPill(
                        label = "Restore",
                        icon = Icons.Outlined.Refresh,
                        onClick = { onRestoreFromTrash(clip) }
                    )
                    ReaderActionPill(
                        label = "Delete Forever",
                        icon = Icons.Outlined.Delete,
                        onClick = { onDeleteForever(clip) }
                    )
                } else {
                    ReaderActionPill(
                        label = if (clip.isArchived) "Unarchive" else "Archive",
                        icon = Icons.Outlined.Archive,
                        onClick = {
                            scope.launch(Dispatchers.IO) { WebClipperEngine.toggleArchive(context, clip.file) }
                            onUpdated()
                        }
                    )
                    ReaderActionPill(
                        label = "Trash",
                        icon = Icons.Outlined.Delete,
                        onClick = { onMoveToTrash(clip) }
                    )
                }
            }

            if (!clip.summary.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = clip.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            if (clip.tags.isNotEmpty()) {
                Text(
                    text = clip.tags.joinToString("  ") { "#$it" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Clean distraction-free Markdown reader rendering
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    bodyMarkdown.lines().forEach { line ->
                        val trimmed = line.trim()
                        when {
                            trimmed.isEmpty() -> Unit
                            trimmed.startsWith("# ") -> Text(
                                text = trimmed.removePrefix("# "),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            trimmed.startsWith("## ") -> Text(
                                text = trimmed.removePrefix("## "),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            trimmed.startsWith("### ") -> Text(
                                text = trimmed.removePrefix("### "),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            trimmed.startsWith("> ") -> Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = trimmed.removePrefix("> ").replace("==", ""),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                            trimmed.startsWith("```") -> Unit
                            else -> Text(
                                text = trimmed,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    lineHeight = 22.sp,
                                    fontFamily = if (trimmed.startsWith("    ")) FontFamily.Monospace else FontFamily.Default
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }

    waybackResult?.let { wbRes ->
        val formattedDate = wbRes.timestamp?.takeIf { it.length >= 8 }?.let { ts ->
            "${ts.substring(0, 4)}-${ts.substring(4, 6)}-${ts.substring(6, 8)}"
        }
        AlertDialog(
            onDismissRequest = { waybackResult = null },
            title = { Text("Wayback Machine") },
            text = {
                Text(
                    if (wbRes.available) {
                        "Archived snapshot found${formattedDate?.let { " ($it)" }.orEmpty()}. Open it or save a fresh snapshot."
                    } else {
                        "No archived snapshot found yet. You can save a fresh snapshot to archive.org now."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val target = if (wbRes.available && !wbRes.snapshotUrl.isNullOrBlank()) wbRes.snapshotUrl else wbRes.saveUrl
                        waybackResult = null
                        if (onOpenBrowser != null) {
                            onOpenBrowser(target)
                            onDismiss()
                        } else {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                        }
                    }
                ) {
                    Text(if (wbRes.available) "Open Snapshot" else "Save Snapshot")
                }
            },
            dismissButton = {
                if (wbRes.available) {
                    TextButton(
                        onClick = {
                            val saveTarget = wbRes.saveUrl
                            waybackResult = null
                            if (onOpenBrowser != null) {
                                onOpenBrowser(saveTarget)
                                onDismiss()
                            } else {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(saveTarget))) }
                            }
                        }
                    ) {
                        Text("Save Fresh")
                    }
                } else {
                    TextButton(onClick = { waybackResult = null }) { Text("Close") }
                }
            }
        )
    }

    if (showHighlightDialog) {
        var highlightText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showHighlightDialog = false },
            title = { Text("Add Highlight") },
            text = {
                OutlinedTextField(
                    value = highlightText,
                    onValueChange = { highlightText = it },
                    minLines = 3,
                    placeholder = { Text("Paste or write a key passage to highlight…") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = highlightText.isNotBlank(),
                    onClick = {
                        val passage = highlightText.trim()
                        showHighlightDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) { WebClipperEngine.addHighlight(context, clip.file, passage) }
                            bodyMarkdown = withContext(Dispatchers.IO) { WebClipperEngine.readClipBody(clip.file) }
                            Toast.makeText(context, "Highlight saved to Markdown", Toast.LENGTH_SHORT).show()
                            onUpdated()
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showHighlightDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showEditTagsDialog) {
        var tagsInput by remember { mutableStateOf(clip.tags.joinToString(", ")) }
        var categoryInput by remember { mutableStateOf(clip.category) }
        AlertDialog(
            onDismissRequest = { showEditTagsDialog = false },
            title = { Text("Edit Tags & Category") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = categoryInput,
                        onValueChange = { categoryInput = it },
                        singleLine = true,
                        label = { Text("Category") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tagsInput,
                        onValueChange = { tagsInput = it },
                        singleLine = false,
                        label = { Text("Tags (comma-separated)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val updatedTags = tagsInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        showEditTagsDialog = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                WebClipperEngine.updateTagsAndCategory(context, clip.file, updatedTags, categoryInput)
                            }
                            Toast.makeText(context, "Bookmark updated", Toast.LENGTH_SHORT).show()
                            onUpdated()
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditTagsDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ReaderActionPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    emphasized: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (emphasized) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .height(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (emphasized) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = if (emphasized) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WebClipBookmarkCard(
    clip: WebClipRecord,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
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
                if (!clip.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(clip.thumbnailUrl)
                            .crossfade(true)
                            .build(),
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

                // Status badges top-right (Pin / Video / Offline MHT)
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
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
                    if (clip.isVideo) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = "Video link",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(12.dp)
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
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!clip.summary.isNullOrBlank()) {
                    Text(
                        text = clip.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (clip.tags.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = clip.tags.take(3).joinToString("  ") { "#$it" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
