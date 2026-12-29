package com.amresalehin.emre.bookmarks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.ui.EmreTextField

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
