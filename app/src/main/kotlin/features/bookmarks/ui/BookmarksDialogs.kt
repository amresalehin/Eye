package com.amresalehin.emre.bookmarks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow

/**
 * Core capture, view/sort, and deletion dialogs for Bookmarks.
 * Tag dialogs live in [BookmarksTagDialogs.kt] and list/rule editors live in [BookmarksOrganizeDialogs.kt].
 */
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
                FileToolScrollableChoicePillRow(
                    options = listOf("URL", "Note", "Image", "PDF"),
                    selectedOption = captureTab,
                    labelFor = { it },
                    onSelect = { captureTab = it }
                )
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
                    BookmarkPillSwitchTrack {
                        listOf(
                            Triple(BookmarkLayoutMode.LIST, "List", Icons.Filled.ViewAgenda),
                            Triple(BookmarkLayoutMode.GRID, "Grid", Icons.Filled.GridView),
                            Triple(BookmarkLayoutMode.MOSAIC, "Mosaic", Icons.Outlined.AutoAwesomeMosaic)
                        ).forEach { (modeOption, label, icon) ->
                            val selected = layoutMode == modeOption
                            BookmarkPillSwitchItem(
                                selected = selected,
                                onClick = { onLayoutModeChange(modeOption) }
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false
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
