package com.amresalehin.emre.bookmarks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow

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
                    val parentOptions = listOf<Pair<String?, String>>(null to "Root")
                        .plus(existingLists.map { it.id to WebClipperEngine.formatListDisplayPath(existingLists, it.id) })
                    FileToolScrollableChoicePillRow(
                        options = parentOptions,
                        selectedOption = parentOptions.firstOrNull { it.first == parentListId },
                        labelFor = { it.second },
                        onSelect = { parentListId = it.first }
                    )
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
                FileToolScrollableChoicePillRow(
                    options = WebClipRuleTrigger.entries,
                    selectedOption = selectedTrigger,
                    labelFor = { it.label },
                    onSelect = { selectedTrigger = it }
                )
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
                val typeOptions = listOf<Pair<String?, String>>(
                    null to "Any type",
                    "link" to "Link",
                    "note" to "Note",
                    "image" to "Image",
                    "pdf" to "PDF"
                )
                FileToolScrollableChoicePillRow(
                    options = typeOptions,
                    selectedOption = typeOptions.firstOrNull { it.first == clipTypeFilter },
                    labelFor = { it.second },
                    onSelect = { clipTypeFilter = it.first }
                )
                EmreTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    singleLine = true,
                    label = { Text("Add tags") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (existingLists.isNotEmpty()) {
                    val listOptions = listOf<Pair<String?, String>>(null to "No list")
                        .plus(existingLists.map { it.id to WebClipperEngine.formatListDisplayPath(existingLists, it.id) })
                    FileToolScrollableChoicePillRow(
                        options = listOptions,
                        selectedOption = listOptions.firstOrNull { it.first == selectedListId },
                        labelFor = { it.second },
                        onSelect = { selectedListId = it.first }
                    )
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
