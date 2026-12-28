package com.amresalehin.emre.metadata

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Monochrome Aves-style bottom sheet for selectively pasting copied metadata groups
 * onto a target photo/video with write-mode selection, C2PA tamper guard, and full Undo support.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetadataPasteBottomSheet(
    targetItem: MediaItem,
    snapshot: CopiedMetadataSnapshot,
    onDismiss: () -> Unit,
    onClearClipboard: () -> Unit = { MetadataClipboard.clear(); onDismiss() }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val availableGroups = remember(snapshot) { snapshot.availableGroups() }
    var selectedGroups by remember(snapshot) { mutableStateOf(snapshot.defaultSelectedGroups()) }
    var replaceKeywords by remember(snapshot) { mutableStateOf(false) }
    var writeMode by remember(snapshot) { mutableStateOf(MetadataWriteMode.AUTO) }
    var isApplying by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingC2paWarning by remember { mutableStateOf<C2paManifestInfo?>(null) }

    fun applyPaste(overrideMode: MetadataWriteMode = writeMode, allowC2paOverride: Boolean = false) {
        if (isApplying || selectedGroups.isEmpty()) return
        val patch = snapshot.toEditPatch(
            selectedGroups = selectedGroups,
            replaceKeywords = replaceKeywords,
            writeMode = overrideMode,
            allowC2paOverride = allowC2paOverride
        )
        if (!patch.hasAnyChange) {
            errorMessage = "Select at least one metadata group to paste."
            return
        }
        isApplying = true
        errorMessage = null
        pendingC2paWarning = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                MetadataWriteEngine.applyEdit(
                    context = context.applicationContext,
                    item = targetItem,
                    patch = patch,
                    batchSummary = "Paste metadata from ${snapshot.sourceName}"
                )
            }
            isApplying = false
            when (outcome) {
                is MetadataWriteOutcome.Success -> {
                    val dest = when {
                        outcome.wroteEmbedded && outcome.wroteSidecar -> "embedded + .xmp"
                        outcome.wroteEmbedded -> "embedded"
                        outcome.wroteSidecar -> ".xmp sidecar"
                        else -> "saved"
                    }
                    Toast.makeText(context, "Pasted metadata ($dest)", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
                is MetadataWriteOutcome.NeedsC2paConfirmation -> {
                    pendingC2paWarning = outcome.c2pa
                }
                is MetadataWriteOutcome.NeedsScopedStoragePermission -> {
                    errorMessage = "Android requires write permission for this file. Try '.xmp sidecar' mode instead."
                }
                is MetadataWriteOutcome.Failure -> {
                    errorMessage = outcome.reason
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .testTag("metadata_paste_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Paste metadata",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "From ${snapshot.sourceName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.basicMarquee()
                    )
                }
                TextButton(onClick = onClearClipboard, enabled = !isApplying) {
                    Text("Clear")
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close", modifier = Modifier.size(20.dp))
                }
            }

            if (availableGroups.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "The copied photo has no transferable metadata fields.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            } else {
                // Select all / none quick toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${selectedGroups.size} of ${availableGroups.size} groups selected",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = {
                            selectedGroups = if (selectedGroups.size == availableGroups.size) {
                                emptySet()
                            } else {
                                availableGroups.toSet()
                            }
                        },
                        enabled = !isApplying
                    ) {
                        Text(if (selectedGroups.size == availableGroups.size) "Deselect all" else "Select all")
                    }
                }

                // Selective group checklist
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableGroups.forEach { group ->
                        val checked = group in selectedGroups
                        val preview = remember(snapshot, group) { snapshot.groupPreview(group) }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (checked) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                                else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(enabled = !isApplying) {
                                    selectedGroups = if (checked) selectedGroups - group else selectedGroups + group
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        selectedGroups = if (isChecked) selectedGroups + group else selectedGroups - group
                                    },
                                    enabled = !isApplying
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = group.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (preview.isNotBlank()) {
                                        Text(
                                            text = preview,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Keyword merge vs replace option
                if (MetadataCopyGroup.KEYWORDS in selectedGroups) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PasteModePill(
                            label = "Merge keywords",
                            selected = !replaceKeywords,
                            enabled = !isApplying,
                            onClick = { replaceKeywords = false }
                        )
                        PasteModePill(
                            label = "Replace keywords",
                            selected = replaceKeywords,
                            enabled = !isApplying,
                            onClick = { replaceKeywords = true }
                        )
                    }
                }

                // Write mode pills
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val modeOptions = listOf(
                        MetadataWriteMode.AUTO to "Smart",
                        MetadataWriteMode.EMBEDDED_ONLY to "Embedded",
                        MetadataWriteMode.SIDECAR_ONLY to ".xmp Sidecar",
                        MetadataWriteMode.BOTH to "Both"
                    )
                    modeOptions.forEach { (mode, label) ->
                        PasteModePill(
                            label = label,
                            selected = writeMode == mode,
                            enabled = !isApplying,
                            onClick = { writeMode = mode }
                        )
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (pendingC2paWarning != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "This file contains C2PA Content Credentials. Writing embedded metadata will invalidate its signature.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PasteModePill(
                                    label = "Save to .xmp",
                                    selected = true,
                                    enabled = !isApplying,
                                    onClick = { applyPaste(overrideMode = MetadataWriteMode.SIDECAR_ONLY) }
                                )
                                PasteModePill(
                                    label = "Overwrite anyway",
                                    selected = false,
                                    enabled = !isApplying,
                                    onClick = { applyPaste(allowC2paOverride = true) }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                // Primary Paste button
                Surface(
                    shape = CircleShape,
                    color = if (selectedGroups.isNotEmpty() && !isApplying) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (selectedGroups.isNotEmpty() && !isApplying) {
                        MaterialTheme.colorScheme.surface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .clickable(enabled = selectedGroups.isNotEmpty() && !isApplying) {
                            applyPaste()
                        }
                        .testTag("metadata_paste_apply_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 13.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isApplying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.ContentPaste,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = if (isApplying) "Pasting…" else "Paste to ${targetItem.name}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PasteModePill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (selected) {
                Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(14.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            )
        }
    }
}
