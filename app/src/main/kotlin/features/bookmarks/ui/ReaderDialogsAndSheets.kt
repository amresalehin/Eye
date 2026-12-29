package com.amresalehin.emre.bookmarks

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderAppearanceSheet(
    readerPrefs: ReaderTypographyPrefs,
    onUpdatePrefs: ((ReaderTypographyPrefs) -> ReaderTypographyPrefs) -> Unit,
    onDismiss: () -> Unit
) {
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
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Appearance",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            // Theme & Typeface Card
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
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Theme",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 8.dp,
                        outlinedRow = false
                    ) {
                        ReaderThemeOption.entries.forEach { opt ->
                            val selected = readerPrefs.theme == opt
                            val displayLabel = if (opt == ReaderThemeOption.SEPIA) "Paper" else opt.label
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onUpdatePrefs { it.copy(theme = opt) } }
                            ) {
                                Text(
                                    text = displayLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

                    Text(
                        text = "Typeface",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 8.dp,
                        outlinedRow = false
                    ) {
                        ReaderFontOption.entries.forEach { opt ->
                            val selected = readerPrefs.font == opt
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onUpdatePrefs { it.copy(font = opt) } }
                            ) {
                                Text(
                                    text = opt.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Size & Line Spacing Card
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
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Size · ${readerPrefs.fontSizeSp.roundToInt()}sp",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onUpdatePrefs { it.copy(fontSizeSp = it.fontSizeSp - 1f) } }
                            ) {
                                Text(
                                    text = "A-",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onUpdatePrefs { it.copy(fontSizeSp = it.fontSizeSp + 1f) } }
                            ) {
                                Text(
                                    text = "A+",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))

                    Text(
                        text = "Spacing",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    CenteredScrollablePillRow(
                        modifier = Modifier.fillMaxWidth(),
                        spacing = 8.dp,
                        outlinedRow = false
                    ) {
                        listOf("Compact" to 1.35f, "Normal" to 1.55f, "Relaxed" to 1.80f).forEach { (label, mult) ->
                            val selected = abs(readerPrefs.lineHeightMultiplier - mult) < 0.08f
                            Surface(
                                shape = CircleShape,
                                color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                onClick = { onUpdatePrefs { it.copy(lineHeightMultiplier = mult) } }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AddHighlightDialog(
    initialText: String,
    onDismiss: () -> Unit,
    onSave: (passage: String, note: String?, tone: String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var highlightText by remember(initialText) { mutableStateOf(initialText) }
    var noteText by remember { mutableStateOf("") }
    var selectedTone by remember { mutableStateOf("yellow") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "Add Highlight",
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
                    listOf(
                        "yellow" to "Soft",
                        "green" to "Medium",
                        "blue" to "Strong",
                        "pink" to "Framed"
                    ).forEach { (key, label) ->
                        val selected = selectedTone == key
                        Surface(
                            shape = CircleShape,
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { selectedTone = key }
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                EmreTextField(
                    value = highlightText,
                    onValueChange = { highlightText = it },
                    minLines = 3,
                    label = { Text("Passage") },
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = {
                        val clipText = clipboard.getText()?.text?.trim().orEmpty()
                        if (clipText.isNotEmpty()) {
                            highlightText = clipText
                        } else {
                            Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Paste from clipboard")
                }
                EmreTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    minLines = 1,
                    maxLines = 3,
                    label = { Text("Note") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = highlightText.isNotBlank(),
                onClick = {
                    val passage = highlightText.trim()
                    val note = noteText.trim().takeIf { it.isNotEmpty() }
                    val tone = selectedTone
                    onDismiss()
                    onSave(passage, note, tone)
                }
            ) { Text("Save", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun PersonalNoteDialog(
    initialNote: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var noteInput by remember(initialNote) { mutableStateOf(initialNote) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "Personal Note",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            EmreTextField(
                value = noteInput,
                onValueChange = { noteInput = it },
                minLines = 4,
                maxLines = 10,
                label = { Text("Note") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onSave(noteInput)
                }
            ) { Text("Save", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun AssignBookmarkListsDialog(
    lists: List<BookmarkList>,
    initialSelectedIds: Set<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit
) {
    var selectedListIds by remember(initialSelectedIds) { mutableStateOf(initialSelectedIds) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "Lists",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                lists.forEach { list ->
                    val checked = list.id in selectedListIds
                    val displayPath = WebClipperEngine.formatListDisplayPath(lists, list.id)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                selectedListIds = if (checked) selectedListIds - list.id else selectedListIds + list.id
                            }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (checked) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = displayPath,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onSave(selectedListIds.toList())
                }
            ) { Text("Save", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun EditBookmarkTagsDialog(
    initialTags: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit
) {
    var tagsInput by remember(initialTags) { mutableStateOf(initialTags.joinToString(", ")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "Tags",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            EmreTextField(
                value = tagsInput,
                onValueChange = { tagsInput = it },
                singleLine = false,
                label = { Text("Tags") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val updatedTags = tagsInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    onDismiss()
                    onSave(updatedTags)
                }
            ) { Text("Save", fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun WaybackResultDialog(
    result: WaybackLookupResult,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val formattedDate = result.timestamp?.takeIf { it.length >= 8 }?.let { ts ->
        "${ts.substring(0, 4)}-${ts.substring(4, 6)}-${ts.substring(6, 8)}"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Wayback Machine", fontWeight = FontWeight.SemiBold) },
        text = {
            Text(
                if (result.available) formattedDate ?: "Snapshot available"
                else "No snapshot found"
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val target = if (result.available && !result.snapshotUrl.isNullOrBlank()) {
                        result.snapshotUrl
                    } else {
                        result.saveUrl
                    }
                    onDismiss()
                    onOpenUrl(target)
                }
            ) {
                Text(
                    if (result.available) "Open Snapshot" else "Save Snapshot",
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            if (result.available) {
                TextButton(
                    onClick = {
                        val saveTarget = result.saveUrl
                        onDismiss()
                        onOpenUrl(saveTarget)
                    }
                ) { Text("Save Fresh") }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}
