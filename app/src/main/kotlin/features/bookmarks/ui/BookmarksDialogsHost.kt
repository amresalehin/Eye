package com.amresalehin.emre.bookmarks

import android.content.Context
import android.widget.Toast
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun BookmarksDialogsHost(
    context: Context,
    scope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
    dialogs: BookmarksDialogsState,
    actions: BookmarksActionRunner,
    settings: WebClipperSettings,
    clips: List<WebClipRecord>,
    trashedClips: List<WebClipRecord>,
    selectedPaths: Set<String>,
    onClearSelection: () -> Unit,
    layoutMode: BookmarkLayoutMode,
    onLayoutModeChange: (BookmarkLayoutMode) -> Unit,
    sortOrder: String,
    onSortOrderChange: (String) -> Unit,
    activeTagFilter: String?,
    onActiveTagFilterChange: (String?) -> Unit,
    onOpenBrowser: ((String) -> Unit)?,
    onPickImage: () -> Unit,
    onPickPdf: () -> Unit,
    onRefresh: () -> Unit
) {
    if (dialogs.showAddUrlDialog) {
        AddBookmarkDialog(
            onDismiss = { dialogs.showAddUrlDialog = false },
            onClipUrl = actions::clipUrlAndToast,
            onSaveNote = actions::saveQuickNote,
            onPickImage = onPickImage,
            onPickPdf = onPickPdf
        )
    }

    if (dialogs.showBulkTagDialog) {
        BulkTagBookmarksDialog(
            selectedCount = selectedPaths.size,
            onDismiss = { dialogs.showBulkTagDialog = false },
            onApplyTags = { tags ->
                val targets = clips.filter { it.file.absolutePath in selectedPaths }.map { it.file }
                onClearSelection()
                scope.launch {
                    withContext(Dispatchers.IO) {
                        WebClipperEngine.bulkAddTags(context, targets, tags)
                    }
                    Toast.makeText(context, "Tagged ${targets.size} bookmark(s)", Toast.LENGTH_SHORT).show()
                    onRefresh()
                }
            }
        )
    }

    if (dialogs.showSortSheet) {
        BookmarksViewAndSortSheet(
            layoutMode = layoutMode,
            sortOrder = sortOrder,
            onLayoutModeChange = onLayoutModeChange,
            onSortOrderSelected = onSortOrderChange,
            onDismiss = { dialogs.showSortSheet = false }
        )
    }

    dialogs.tagToRename?.let { oldTag ->
        RenameBookmarkTagDialog(
            oldTag = oldTag,
            onDismiss = { dialogs.tagToRename = null },
            onConfirmRename = { targetNew ->
                scope.launch {
                    val count = withContext(Dispatchers.IO) {
                        WebClipperEngine.renameTag(context, oldTag, targetNew)
                    }
                    if (activeTagFilter.equals(oldTag, ignoreCase = true)) {
                        onActiveTagFilterChange(targetNew)
                    }
                    Toast.makeText(context, "Updated $count bookmark(s)", Toast.LENGTH_SHORT).show()
                    onRefresh()
                }
            }
        )
    }

    dialogs.tagToDelete?.let { targetTag ->
        DeleteBookmarkTagDialog(
            targetTag = targetTag,
            onDismiss = { dialogs.tagToDelete = null },
            onConfirmDelete = {
                scope.launch {
                    val count = withContext(Dispatchers.IO) {
                        WebClipperEngine.deleteTag(context, targetTag, includeChildren = true)
                    }
                    if (activeTagFilter.equals(targetTag, ignoreCase = true)) {
                        onActiveTagFilterChange(null)
                    }
                    Toast.makeText(context, "Removed from $count bookmark(s)", Toast.LENGTH_SHORT).show()
                    onRefresh()
                }
            }
        )
    }

    if (dialogs.showAddListDialog) {
        val currentEditList = dialogs.editingList
        EditBookmarkListDialog(
            editingList = currentEditList,
            existingLists = settings.lists,
            onDismiss = { dialogs.editingList = null; dialogs.showAddListDialog = false },
            onSave = { listName, parentListId ->
                if (currentEditList != null) {
                    WebClipperEngine.updateList(context, currentEditList.id, listName, parentListId)
                } else {
                    WebClipperEngine.addList(context, listName, parentListId)
                }
            }
        )
    }

    if (dialogs.showAddSmartListDialog) {
        val currentEditSmart = dialogs.editingSmartList
        EditSmartBookmarkListDialog(
            editingSmartList = currentEditSmart,
            onDismiss = { dialogs.editingSmartList = null; dialogs.showAddSmartListDialog = false },
            onSave = { name, query, tag, unreadOnly, pinnedOnly, maxReadingMinutes ->
                if (currentEditSmart != null) {
                    WebClipperEngine.updateSmartList(
                        context = context,
                        smartListId = currentEditSmart.id,
                        name = name,
                        query = query,
                        tag = tag,
                        clipType = currentEditSmart.clipType,
                        unreadOnly = unreadOnly,
                        pinnedOnly = pinnedOnly,
                        maxReadingMinutes = maxReadingMinutes
                    )
                } else {
                    WebClipperEngine.addSmartList(
                        context = context,
                        name = name,
                        query = query,
                        tag = tag,
                        unreadOnly = unreadOnly,
                        pinnedOnly = pinnedOnly,
                        maxReadingMinutes = maxReadingMinutes
                    )
                }
            }
        )
    }

    if (dialogs.showAddRuleDialog) {
        val currentEditRule = dialogs.editingRule
        EditAutoRuleDialog(
            editingRule = currentEditRule,
            existingLists = settings.lists,
            onDismiss = { dialogs.editingRule = null; dialogs.showAddRuleDialog = false },
            onSave = { trigger, urlContains, titleContains, hasTag, clipTypeFilter, addTags, addToListId, autoPin, autoArchive, saveOfflineArchive ->
                if (currentEditRule != null) {
                    WebClipperEngine.updateRule(
                        context = context,
                        ruleId = currentEditRule.id,
                        urlContains = urlContains,
                        tags = addTags,
                        autoPin = autoPin,
                        trigger = trigger,
                        titleContains = titleContains,
                        hasTag = hasTag,
                        clipTypeFilter = clipTypeFilter,
                        addToListId = addToListId,
                        autoArchive = autoArchive,
                        saveOfflineArchive = saveOfflineArchive
                    )
                } else {
                    WebClipperEngine.addRule(
                        context = context,
                        urlContains = urlContains,
                        tags = addTags,
                        autoPin = autoPin,
                        trigger = trigger,
                        titleContains = titleContains,
                        hasTag = hasTag,
                        clipTypeFilter = clipTypeFilter,
                        addToListId = addToListId,
                        autoArchive = autoArchive,
                        saveOfflineArchive = saveOfflineArchive
                    )
                }
            }
        )
    }

    dialogs.pendingTidyPlan?.let { plan ->
        TagTidyPreviewDialog(
            plan = plan,
            onDismiss = { dialogs.pendingTidyPlan = null },
            onConfirmApply = {
                scope.launch {
                    val res = WebClipperEngine.applyTidyUpTags(context, plan)
                    onRefresh()
                    val snackRes = snackbarHostState.showSnackbar(
                        message = "Tidied ${res.mergedTagCount} tag(s) across ${res.updatedClipCount} clip(s)",
                        actionLabel = if (res.previousTagsByPath.isNotEmpty()) "Undo" else null,
                        duration = SnackbarDuration.Long
                    )
                    if (snackRes == SnackbarResult.ActionPerformed && res.previousTagsByPath.isNotEmpty()) {
                        WebClipperEngine.undoTidyUpTags(context, res.previousTagsByPath)
                        onRefresh()
                    }
                }
            }
        )
    }

    if (dialogs.showDeleteConfirm) {
        ConfirmDeleteBookmarksDialog(
            selectedCount = selectedPaths.size,
            onDismiss = { dialogs.showDeleteConfirm = false },
            onConfirmDelete = {
                val toDelete = trashedClips.filter { it.file.absolutePath in selectedPaths }
                onClearSelection()
                scope.launch {
                    withContext(Dispatchers.IO) {
                        toDelete.forEach { WebClipperEngine.deleteClip(context, it) }
                    }
                    onRefresh()
                }
            }
        )
    }

    if (dialogs.showEmptyTrashConfirm) {
        ConfirmEmptyTrashDialog(
            trashedCount = trashedClips.size,
            onDismiss = { dialogs.showEmptyTrashConfirm = false },
            onConfirmEmpty = {
                scope.launch {
                    val removed = withContext(Dispatchers.IO) { WebClipperEngine.emptyTrash(context) }
                    Toast.makeText(context, "Removed $removed bookmark(s)", Toast.LENGTH_SHORT).show()
                    onRefresh()
                }
            }
        )
    }

    dialogs.quickActionClip?.let { target ->
        BookmarkQuickActionSheet(
            clip = target,
            hasLists = settings.lists.isNotEmpty(),
            onDismiss = { dialogs.quickActionClip = null },
            onToggleRead = {
                val wasRead = target.isRead
                scope.launch {
                    withContext(Dispatchers.IO) { WebClipperEngine.toggleRead(context, target.file) }
                    onRefresh()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        if (wasRead) "Marked unread" else "Marked read",
                        duration = SnackbarDuration.Short
                    )
                }
            },
            onTogglePin = {
                scope.launch {
                    withContext(Dispatchers.IO) { WebClipperEngine.togglePin(context, target.file) }
                    onRefresh()
                }
            },
            onToggleArchive = { actions.toggleArchiveWithUndo(target) },
            onEditTags = { dialogs.quickEditTagsClip = target },
            onAssignLists = { dialogs.quickAssignListsClip = target },
            onOpenBrowser = onOpenBrowser,
            onMoveToTrash = { actions.trashWithUndo(listOf(target)) }
        )
    }

    dialogs.quickEditTagsClip?.let { target ->
        EditBookmarkTagsDialog(
            initialTags = target.tags,
            onDismiss = { dialogs.quickEditTagsClip = null },
            onSave = { updatedTags ->
                scope.launch {
                    withContext(Dispatchers.IO) { WebClipperEngine.updateTags(context, target.file, updatedTags) }
                    onRefresh()
                }
            }
        )
    }

    dialogs.quickAssignListsClip?.let { target ->
        AssignBookmarkListsDialog(
            lists = settings.lists,
            initialSelectedIds = target.listIds.toSet(),
            onDismiss = { dialogs.quickAssignListsClip = null },
            onSave = { selectedIds ->
                scope.launch {
                    withContext(Dispatchers.IO) { WebClipperEngine.setClipLists(context, target.file, selectedIds) }
                    onRefresh()
                }
            }
        )
    }
}
