package com.amresalehin.emre.bookmarks

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Stable
internal class BookmarksDialogsState {
    var showSortSheet by mutableStateOf(false)
    var tagToRename by mutableStateOf<String?>(null)
    var tagToDelete by mutableStateOf<String?>(null)
    var showAddUrlDialog by mutableStateOf(false)
    var showAddRuleDialog by mutableStateOf(false)
    var editingRule by mutableStateOf<WebClipRule?>(null)
    var showAddListDialog by mutableStateOf(false)
    var editingList by mutableStateOf<BookmarkList?>(null)
    var showAddSmartListDialog by mutableStateOf(false)
    var editingSmartList by mutableStateOf<SmartBookmarkList?>(null)
    var pendingTidyPlan by mutableStateOf<TagTidyPlan?>(null)
    var showBulkTagDialog by mutableStateOf(false)
    var showDeleteConfirm by mutableStateOf(false)
    var showEmptyTrashConfirm by mutableStateOf(false)
    var quickActionClip by mutableStateOf<WebClipRecord?>(null)
    var quickEditTagsClip by mutableStateOf<WebClipRecord?>(null)
    var quickAssignListsClip by mutableStateOf<WebClipRecord?>(null)
}

internal class BookmarksActionRunner(
    private val context: Context,
    private val scope: CoroutineScope,
    private val snackbarHostState: SnackbarHostState,
    private val dialogs: BookmarksDialogsState,
    private val onRefresh: (fromPull: Boolean) -> Unit,
    private val onCapturingBulkScreenshotsChange: (Boolean) -> Unit
) {
    fun clipUrlAndToast(targetUrl: String) {
        scope.launch {
            val res = WebClipperEngine.enqueueDurableUrlClip(context, targetUrl)
            val msg = when (res) {
                is WebClipResult.Saved -> if (res.updatedExisting) "Refreshing bookmark…" else "Saved! Enriching in background…"
                is WebClipResult.DuplicateSkipped -> "Already bookmarked: ${res.existing.title}"
                is WebClipResult.Failed -> "Clip failed: ${res.message}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            onRefresh(false)
        }
    }

    fun previewTidyTags() {
        scope.launch {
            val plan = WebClipperEngine.previewTidyUpTags(context)
            if (plan.affectedClipCount == 0 && plan.merges.isEmpty()) {
                Toast.makeText(context, "All tags are already tidy", Toast.LENGTH_SHORT).show()
            } else {
                dialogs.pendingTidyPlan = plan
            }
        }
    }

    fun retryFailedClips() {
        scope.launch {
            val queued = withContext(Dispatchers.IO) { WebClipperEngine.retryFailedClips(context) }
            Toast.makeText(context, "Retrying $queued clip(s)…", Toast.LENGTH_SHORT).show()
            onRefresh(false)
        }
    }

    fun trashWithUndo(targets: List<WebClipRecord>) {
        if (targets.isEmpty()) return
        scope.launch {
            val movedFiles = withContext(Dispatchers.IO) {
                targets.mapNotNull { WebClipperEngine.moveToTrash(context, it) }
            }
            onRefresh(false)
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
                onRefresh(false)
            }
        }
    }

    fun toggleArchiveWithUndo(target: WebClipRecord) {
        val wasArchived = target.isArchived
        scope.launch {
            withContext(Dispatchers.IO) {
                WebClipperEngine.toggleArchive(context, target.file)
            }
            onRefresh(false)
            snackbarHostState.currentSnackbarData?.dismiss()
            val label = if (wasArchived) "Moved back to Library" else "Archived bookmark"
            val result = snackbarHostState.showSnackbar(
                message = label,
                actionLabel = "Undo",
                withDismissAction = true,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                withContext(Dispatchers.IO) {
                    WebClipperEngine.toggleArchive(context, target.file)
                }
                onRefresh(false)
            }
        }
    }

    fun restoreFromTrashWithSnackbar(clip: WebClipRecord, message: String = "Restored bookmark") {
        scope.launch {
            withContext(Dispatchers.IO) { WebClipperEngine.restoreFromTrash(context, clip.file) }
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
            onRefresh(false)
        }
    }

    fun deleteForeverWithSnackbar(clip: WebClipRecord) {
        scope.launch {
            withContext(Dispatchers.IO) { WebClipperEngine.deleteClip(context, clip) }
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar("Deleted permanently", duration = SnackbarDuration.Short)
            onRefresh(false)
        }
    }

    fun bulkRestore(targets: List<WebClipRecord>) {
        scope.launch {
            withContext(Dispatchers.IO) {
                targets.forEach { WebClipperEngine.restoreFromTrash(context, it.file) }
            }
            Toast.makeText(context, "Restored ${targets.size} bookmark(s)", Toast.LENGTH_SHORT).show()
            onRefresh(false)
        }
    }

    fun bulkToggleRead(targets: List<WebClipRecord>) {
        val markAsRead = targets.any { !it.isRead }
        scope.launch {
            withContext(Dispatchers.IO) {
                WebClipperEngine.bulkMarkRead(context, targets.map { it.file }, markAsRead)
            }
            Toast.makeText(
                context,
                if (markAsRead) "Marked ${targets.size} as read" else "Marked ${targets.size} as unread",
                Toast.LENGTH_SHORT
            ).show()
            onRefresh(false)
        }
    }

    fun bulkCaptureScreenshots(targets: List<WebClipRecord>) {
        onCapturingBulkScreenshotsChange(true)
        Toast.makeText(context, "Capturing ${targets.size} screenshot(s)…", Toast.LENGTH_SHORT).show()
        scope.launch {
            var saved = 0
            for (target in targets) {
                val res = WebClipperEngine.captureManualScreenshot(context, target)
                if (res is WebClipResult.Saved) saved++
            }
            onCapturingBulkScreenshotsChange(false)
            Toast.makeText(
                context,
                if (saved > 0) "Captured $saved/${targets.size} screenshot(s)" else "Could not capture screenshot",
                Toast.LENGTH_SHORT
            ).show()
            onRefresh(false)
        }
    }

    fun bulkToggleArchive(targets: List<WebClipRecord>) {
        scope.launch {
            withContext(Dispatchers.IO) {
                targets.forEach { WebClipperEngine.toggleArchive(context, it.file) }
            }
            Toast.makeText(context, "Updated archive for ${targets.size} bookmark(s)", Toast.LENGTH_SHORT).show()
            onRefresh(false)
        }
    }

    fun saveQuickNote(title: String?, body: String, tags: List<String>) {
        scope.launch {
            val res = WebClipperEngine.saveQuickNoteBookmark(context, title, body, tags)
            val msg = when (res) {
                is WebClipResult.Saved -> "Saved note"
                is WebClipResult.DuplicateSkipped -> "Already saved"
                is WebClipResult.Failed -> "Save failed: ${res.message}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            onRefresh(false)
        }
    }

    fun saveImageBookmark(uri: Uri) {
        scope.launch {
            Toast.makeText(context, "Saving image & running OCR…", Toast.LENGTH_SHORT).show()
            val res = WebClipperEngine.saveImageBookmark(context, uri)
            val msg = when (res) {
                is WebClipResult.Saved -> "Saved image bookmark (OCR indexed)"
                is WebClipResult.DuplicateSkipped -> "Already saved"
                is WebClipResult.Failed -> "Save failed: ${res.message}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            onRefresh(false)
        }
    }

    fun savePdfBookmark(uri: Uri) {
        scope.launch {
            Toast.makeText(context, "Extracting PDF…", Toast.LENGTH_SHORT).show()
            val res = WebClipperEngine.savePdfBookmark(context, uri)
            val msg = when (res) {
                is WebClipResult.Saved -> "Saved PDF bookmark"
                is WebClipResult.DuplicateSkipped -> "Already saved"
                is WebClipResult.Failed -> "Save failed: ${res.message}"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            onRefresh(false)
        }
    }

    fun importBookmarksHtml(uri: Uri) {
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
                    "Imported ${result.importedCount} bookmarks (${result.skippedDuplicates} duplicates skipped).",
                    Toast.LENGTH_LONG
                ).show()
                onRefresh(false)
            } else {
                Toast.makeText(context, "Could not read HTML bookmark file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun exportHighlights() {
        scope.launch {
            val file = WebClipperEngine.exportHighlightsMarkdown(context)
            Toast.makeText(context, "Saved ${file.name}", Toast.LENGTH_LONG).show()
        }
    }

    fun exportBookmarksHtml() {
        scope.launch {
            val file = WebClipperEngine.exportNetscapeBookmarksHtml(context)
            Toast.makeText(context, "Exported ${file.name}", Toast.LENGTH_LONG).show()
        }
    }
}
