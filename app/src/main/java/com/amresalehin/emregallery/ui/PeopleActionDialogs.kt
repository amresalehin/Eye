package com.amresalehin.emregallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.face.PersonSummary

@Composable
internal fun PeopleRenamePersonDialog(
    renameValue: String,
    onRenameValueChange: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (renameValue.isBlank()) "Name this person" else "Rename person") },
        text = {
            OutlinedTextField(
                value = renameValue,
                onValueChange = onRenameValueChange,
                singleLine = true,
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(renameValue.trim()) },
                enabled = renameValue.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun PeopleMergePersonDialog(
    sourcePerson: PersonSummary,
    mergeCandidates: List<PersonSummary>,
    selectedTargetMergeId: String?,
    onSelectTarget: (String) -> Unit,
    onConfirmMerge: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Merge with someone") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Select the person to combine with ${if (sourcePerson.isNamed) sourcePerson.displayName else "this person"}:",
                    style = MaterialTheme.typography.bodySmall
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(mergeCandidates, key = { it.id }) { candidate ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selectedTargetMergeId == candidate.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectTarget(candidate.id) }
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedTargetMergeId == candidate.id,
                                    onClick = { onSelectTarget(candidate.id) }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (candidate.isNamed) candidate.displayName else "Unnamed (${candidate.faceCount} photos)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val targetMerge = selectedTargetMergeId
                    if (targetMerge != null) {
                        onConfirmMerge(targetMerge)
                    }
                },
                enabled = selectedTargetMergeId != null
            ) {
                Text("Merge")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
internal fun PeopleSinglePhotoActionDialog(
    onSetCover: () -> Unit,
    onReassignFace: () -> Unit,
    onRemoveFace: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Photo options") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onSetCover,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Photo, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Use as representative cover")
                }
                TextButton(
                    onClick = onReassignFace,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Reassign face to another person")
                }
                TextButton(
                    onClick = onRemoveFace,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                ) {
                    Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Remove face from this person")
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
