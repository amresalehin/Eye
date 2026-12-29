package com.amresalehin.emre.bookmarks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow

@Composable
internal fun AddBookmarkDialog(
    onDismiss: () -> Unit,
    onClipUrl: (String) -> Unit,
    onSaveNote: (title: String?, body: String, tags: List<String>) -> Unit,
    onPickImage: () -> Unit,
    onPickPdf: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val clipboardCandidate = remember {
        clipboard.getText()?.text?.trim()?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }.orEmpty()
    }
    var captureTab by remember { mutableStateOf("URL") }
    var urlInput by remember { mutableStateOf(clipboardCandidate) }
    var noteTitleInput by remember { mutableStateOf("") }
    var noteBodyInput by remember { mutableStateOf("") }
    var noteTagsInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "Add Bookmark",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CenteredScrollablePillRow(
                    modifier = Modifier.fillMaxWidth(),
                    spacing = 6.dp,
                    outlinedRow = false
                ) {
                    listOf("URL", "Note", "Image", "PDF").forEach { tab ->
                        val selected = captureTab == tab
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { captureTab = tab }
                        ) {
                            Text(
                                text = tab,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                when (captureTab) {
                    "URL" -> {
                        EmreTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            singleLine = true,
                            placeholder = { Text("https://") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    "Note" -> {
                        EmreTextField(
                            value = noteTitleInput,
                            onValueChange = { noteTitleInput = it },
                            singleLine = true,
                            label = { Text("Title") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = noteBodyInput,
                            onValueChange = { noteBodyInput = it },
                            minLines = 3,
                            maxLines = 6,
                            label = { Text("Note") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = noteTagsInput,
                            onValueChange = { noteTagsInput = it },
                            singleLine = true,
                            label = { Text("Tags") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    "Image" -> {
                        Button(
                            onClick = {
                                onDismiss()
                                onPickImage()
                            },
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Pick Image (OCR)") }
                    }
                    "PDF" -> {
                        Button(
                            onClick = {
                                onDismiss()
                                onPickPdf()
                            },
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Pick PDF") }
                    }
                }
            }
        },
        confirmButton = {
            if (captureTab == "URL") {
                TextButton(
                    enabled = urlInput.trim().startsWith("http", ignoreCase = true),
                    onClick = {
                        val target = urlInput.trim()
                        onDismiss()
                        onClipUrl(target)
                    }
                ) { Text("Clip", fontWeight = FontWeight.SemiBold) }
            } else if (captureTab == "Note") {
                TextButton(
                    enabled = noteBodyInput.isNotBlank(),
                    onClick = {
                        val t = noteTitleInput.trim().ifEmpty { null }
                        val b = noteBodyInput.trim()
                        val tags = noteTagsInput.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                        onDismiss()
                        onSaveNote(t, b, tags)
                    }
                ) { Text("Save", fontWeight = FontWeight.SemiBold) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun BulkTagBookmarksDialog(
    selectedCount: Int,
    onDismiss: () -> Unit,
    onApplyTags: (List<String>) -> Unit
) {
    var bulkTagsInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "Tag $selectedCount Bookmarks",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            EmreTextField(
                value = bulkTagsInput,
                onValueChange = { bulkTagsInput = it },
                singleLine = true,
                label = { Text("Tags") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = bulkTagsInput.isNotBlank(),
                onClick = {
                    val tags = bulkTagsInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    onDismiss()
                    onApplyTags(tags)
                }
            ) { Text("Apply", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookmarksViewAndSortSheet(
    layoutMode: BookmarkLayoutMode,
    sortOrder: String,
    onLayoutModeChange: (BookmarkLayoutMode) -> Unit,
    onSortOrderSelected: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sortOptions = listOf("Relevance", "Newest", "Oldest", "Unread First", "Shortest Read", "Longest Read", "Title A–Z")
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "View & Sort",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            // Layout section card (borderless CircleShape choice pills)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Layout",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 8.dp,
                        outlinedRow = false
                    ) {
                        listOf(
                            Triple(BookmarkLayoutMode.LIST, "List", Icons.Filled.ViewAgenda),
                            Triple(BookmarkLayoutMode.GRID, "Grid", Icons.Filled.GridView),
                            Triple(BookmarkLayoutMode.MOSAIC, "Mosaic", Icons.Outlined.AutoAwesomeMosaic)
                        ).forEach { (modeOption, label, icon) ->
                            val selected = layoutMode == modeOption
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onLayoutModeChange(modeOption) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Sort section card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Sort by",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp)
                    )
                    sortOptions.forEachIndexed { index, option ->
                        val selected = sortOrder == option
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSortOrderSelected(option)
                                    onDismiss()
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = option,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (index < sortOptions.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RenameBookmarkTagDialog(
    oldTag: String,
    onDismiss: () -> Unit,
    onConfirmRename: (String) -> Unit
) {
    var newTagInput by remember(oldTag) { mutableStateOf(oldTag) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Rename Tag", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
        text = {
            EmreTextField(
                value = newTagInput,
                onValueChange = { newTagInput = it },
                singleLine = true,
                label = { Text("Tag") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = newTagInput.trim().isNotEmpty() && !newTagInput.trim().equals(oldTag, ignoreCase = true),
                onClick = {
                    val targetNew = newTagInput.trim()
                    onDismiss()
                    onConfirmRename(targetNew)
                }
            ) { Text("Rename", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun DeleteBookmarkTagDialog(
    targetTag: String,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Delete Tag?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
        text = { Text("Remove \"$targetTag\" from all bookmarks.") },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirmDelete()
                }
            ) { Text("Delete", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun EditBookmarkListDialog(
    editingList: BookmarkList?,
    existingLists: List<BookmarkList>,
    onDismiss: () -> Unit,
    onSave: (name: String, parentListId: String?) -> Unit
) {
    var listName by remember(editingList) { mutableStateOf(editingList?.name.orEmpty()) }
    var parentListId by remember(editingList) { mutableStateOf(editingList?.parentId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = if (editingList != null) "Edit List" else "New List",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EmreTextField(
                    value = listName,
                    onValueChange = { listName = it },
                    singleLine = true,
                    label = { Text("Name") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (existingLists.isNotEmpty()) {
                    Text("Parent (optional)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 6.dp,
                        outlinedRow = false
                    ) {
                        listOf<Pair<String?, String>>(null to "Root")
                            .plus(existingLists.map { it.id to WebClipperEngine.formatListDisplayPath(existingLists, it.id) })
                            .forEach { (id, label) ->
                                val selected = parentListId == id
                                Surface(
                                    shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.clip(CircleShape).clickable { parentListId = id }
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = listName.trim().isNotEmpty(),
                onClick = {
                    onSave(listName, parentListId)
                    onDismiss()
                }
            ) { Text(if (editingList != null) "Save" else "Create", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun EditSmartBookmarkListDialog(
    editingSmartList: SmartBookmarkList?,
    onDismiss: () -> Unit,
    onSave: (name: String, query: String, tag: String?, unreadOnly: Boolean, pinnedOnly: Boolean, maxReadingMinutes: Int?) -> Unit
) {
    var smartName by remember(editingSmartList) { mutableStateOf(editingSmartList?.name.orEmpty()) }
    var smartQuery by remember(editingSmartList) { mutableStateOf(editingSmartList?.query.orEmpty()) }
    var smartTag by remember(editingSmartList) { mutableStateOf(editingSmartList?.tag.orEmpty()) }
    var smartMaxMin by remember(editingSmartList) { mutableStateOf(editingSmartList?.maxReadingMinutes?.toString().orEmpty()) }
    var smartUnread by remember(editingSmartList) { mutableStateOf(editingSmartList?.unreadOnly ?: false) }
    var smartPinned by remember(editingSmartList) { mutableStateOf(editingSmartList?.pinnedOnly ?: false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = if (editingSmartList != null) "Edit Smart List" else "New Smart List",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EmreTextField(
                    value = smartName,
                    onValueChange = { smartName = it },
                    singleLine = true,
                    label = { Text("Name") },
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = smartQuery,
                    onValueChange = { smartQuery = it },
                    singleLine = true,
                    label = { Text("Query") },
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = smartTag,
                    onValueChange = { smartTag = it },
                    singleLine = true,
                    label = { Text("Tag") },
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = smartMaxMin,
                    onValueChange = { smartMaxMin = it.filter(Char::isDigit) },
                    singleLine = true,
                    label = { Text("Max reading minutes") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        Triple("Unread only", smartUnread, { smartUnread = !smartUnread }),
                        Triple("Pinned only", smartPinned, { smartPinned = !smartPinned })
                    ).forEach { (label, selected, onToggle) ->
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.clip(CircleShape).clickable(onClick = onToggle)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = smartName.trim().isNotEmpty(),
                onClick = {
                    onSave(
                        smartName,
                        smartQuery,
                        smartTag.trim().ifEmpty { null },
                        smartUnread,
                        smartPinned,
                        smartMaxMin.toIntOrNull()
                    )
                    onDismiss()
                }
            ) { Text(if (editingSmartList != null) "Save" else "Create", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun EditAutoRuleDialog(
    editingRule: WebClipRule?,
    existingLists: List<BookmarkList>,
    onDismiss: () -> Unit,
    onSave: (
        trigger: WebClipRuleTrigger,
        urlContains: String,
        titleContains: String,
        hasTag: String,
        clipTypeFilter: String?,
        addTags: List<String>,
        addToListId: String?,
        autoPin: Boolean,
        autoArchive: Boolean,
        saveOfflineArchive: Boolean
    ) -> Unit
) {
    var selectedTrigger by remember(editingRule) { mutableStateOf(editingRule?.trigger ?: WebClipRuleTrigger.ON_SAVE) }
    var urlPattern by remember(editingRule) { mutableStateOf(editingRule?.urlContains.orEmpty()) }
    var titlePattern by remember(editingRule) { mutableStateOf(editingRule?.titleContains.orEmpty()) }
    var hasTagPattern by remember(editingRule) { mutableStateOf(editingRule?.hasTag.orEmpty()) }
    var clipTypeFilter by remember(editingRule) { mutableStateOf(editingRule?.clipTypeFilter) }
    var tagsText by remember(editingRule) { mutableStateOf(editingRule?.addTags?.joinToString(", ").orEmpty()) }
    var selectedListId by remember(editingRule) { mutableStateOf(editingRule?.addToListId) }
    var autoPin by remember(editingRule) { mutableStateOf(editingRule?.autoPin ?: false) }
    var autoArchive by remember(editingRule) { mutableStateOf(editingRule?.autoArchive ?: false) }
    var saveOfflineMht by remember(editingRule) { mutableStateOf(editingRule?.saveOfflineArchive ?: false) }
    val hasCondition = urlPattern.isNotBlank() || titlePattern.isNotBlank() || hasTagPattern.isNotBlank() || clipTypeFilter != null

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = if (editingRule != null) "Edit Auto-Rule" else "Add Auto-Rule",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CenteredScrollablePillRow(
                    modifier = Modifier.fillMaxWidth(),
                    spacing = 6.dp,
                    outlinedRow = false
                ) {
                    WebClipRuleTrigger.entries.forEach { trig ->
                        val selected = selectedTrigger == trig
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.clip(CircleShape).clickable { selectedTrigger = trig }
                        ) {
                            Text(
                                text = trig.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                EmreTextField(
                    value = urlPattern,
                    onValueChange = { urlPattern = it },
                    singleLine = true,
                    label = { Text("URL contains") },
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = titlePattern,
                    onValueChange = { titlePattern = it },
                    singleLine = true,
                    label = { Text("Title contains") },
                    modifier = Modifier.fillMaxWidth()
                )
                EmreTextField(
                    value = hasTagPattern,
                    onValueChange = { hasTagPattern = it },
                    singleLine = true,
                    label = { Text("Has tag") },
                    modifier = Modifier.fillMaxWidth()
                )
                CenteredScrollablePillRow(
                    modifier = Modifier.fillMaxWidth(),
                    spacing = 6.dp,
                    outlinedRow = false
                ) {
                    listOf<Pair<String?, String>>(null to "Any type", "link" to "Link", "note" to "Note", "image" to "Image", "pdf" to "PDF").forEach { (typeVal, label) ->
                        val selected = clipTypeFilter == typeVal
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.clip(CircleShape).clickable { clipTypeFilter = typeVal }
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                EmreTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    singleLine = true,
                    label = { Text("Add tags") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (existingLists.isNotEmpty()) {
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 6.dp,
                        outlinedRow = false
                    ) {
                        listOf<Pair<String?, String>>(null to "No list")
                            .plus(existingLists.map { it.id to WebClipperEngine.formatListDisplayPath(existingLists, it.id) })
                            .forEach { (id, label) ->
                                val selected = selectedListId == id
                                Surface(
                                    shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.clip(CircleShape).clickable { selectedListId = id }
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        Triple("Pin", autoPin, { autoPin = !autoPin }),
                        Triple("Archive", autoArchive, { autoArchive = !autoArchive }),
                        Triple("MHT", saveOfflineMht, { saveOfflineMht = !saveOfflineMht })
                    ).forEach { (label, selected, onToggle) ->
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.clip(CircleShape).clickable(onClick = onToggle)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = hasCondition,
                onClick = {
                    val tags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    onSave(
                        selectedTrigger,
                        urlPattern,
                        titlePattern,
                        hasTagPattern,
                        clipTypeFilter,
                        tags,
                        selectedListId,
                        autoPin,
                        autoArchive,
                        saveOfflineMht
                    )
                    onDismiss()
                }
            ) { Text("Save", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun TagTidyPreviewDialog(
    plan: TagTidyPlan,
    onDismiss: () -> Unit,
    onConfirmApply: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Preview Tag Cleanup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${plan.affectedClipCount} bookmark(s) will be updated.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (plan.merges.isNotEmpty()) {
                    plan.merges.entries.take(25).forEach { (from, to) ->
                        Text(
                            text = "$from → $to",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (plan.merges.size > 25) {
                        Text(
                            text = "…and ${plan.merges.size - 25} more merge(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Text(
                        text = "Normalizes tag casing and separators.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirmApply()
                }
            ) { Text("Apply", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun ConfirmDeleteBookmarksDialog(
    selectedCount: Int,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Delete $selectedCount bookmark(s)?", fontWeight = FontWeight.SemiBold) },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirmDelete()
                }
            ) { Text("Delete Forever", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun ConfirmEmptyTrashDialog(
    trashedCount: Int,
    onDismiss: () -> Unit,
    onConfirmEmpty: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Empty Trash ($trashedCount)?", fontWeight = FontWeight.SemiBold) },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirmEmpty()
                }
            ) { Text("Empty Trash", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
