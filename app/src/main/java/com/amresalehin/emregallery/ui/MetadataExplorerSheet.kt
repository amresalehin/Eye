package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.metadata.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Compact card embedded in ViewerDetailsDrawer to launch the full Metadata Explorer,
 * single-item metadata/date/GPS editor, sidecar export, privacy-scrubbed share, and undo history.
 */
@Composable
fun MetadataManagementDrawerCard(
    item: MediaItem,
    allMediaByUri: Map<String, MediaItem>,
    onOpenExplorer: (UnifiedMediaMetadata) -> Unit,
    onOpenEditor: (UnifiedMediaMetadata) -> Unit,
    onOpenUndoHistory: () -> Unit,
    onPrivacyShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val syncVersion by MetadataSyncEvents.version.collectAsState()
    var unified by remember(item.uri) { mutableStateOf<UnifiedMediaMetadata?>(null) }
    var isExportingSidecar by remember { mutableStateOf(false) }
    var showSmartRedaction by remember { mutableStateOf(false) }
    var showQuickEdit by remember { mutableStateOf(false) }
    var showForensics by remember { mutableStateOf(false) }
    var showTranscript by remember { mutableStateOf(false) }

    LaunchedEffect(item.uri, syncVersion) {
        unified = withContext(Dispatchers.IO) {
            runCatching {
                UnifiedMetadataExtractor.extract(context, item, includeAllTags = true)
            }.getOrNull()
        }
    }

    val meta = unified
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Metadata & Provenance",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (meta != null) {
                    Text(
                        text = "${meta.allTags.size} tags",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (meta != null) {
                // Badges row: Provenance, C2PA, Sidecar, HDR, Conflicts
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (meta.captureDateSource != MetadataSource.UNKNOWN) {
                        MetadataBadgePill("Date: ${meta.captureDateSource.displayName}")
                    }
                    if (meta.c2pa.present) {
                        MetadataBadgePill(
                            text = if (meta.c2pa.aiGenerated) "C2PA · AI" else "C2PA Verified",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    if (meta.hasSidecarXmp) {
                        MetadataBadgePill(".xmp Sidecar")
                    }
                    if (meta.hasTakeoutJson) {
                        MetadataBadgePill("Takeout JSON")
                    }
                    if (meta.video?.isHdr == true) {
                        MetadataBadgePill(meta.video.hdrFormat)
                    }
                    if (meta.computational.isUltraHdr) {
                        MetadataBadgePill("Ultra HDR")
                    }
                    if (meta.computational.isMotionPhoto) {
                        MetadataBadgePill("Motion Photo")
                    }
                    if (meta.hasConflict) {
                        MetadataBadgePill(
                            text = "${meta.conflicts.size} Conflict${if (meta.conflicts.size > 1) "s" else ""}",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            // Primary actions row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = { meta?.let(onOpenExplorer) },
                    enabled = meta != null,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Explorer", style = MaterialTheme.typography.labelMedium)
                }
                FilledTonalButton(
                    onClick = { meta?.let(onOpenEditor) },
                    enabled = meta != null,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Edit", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = {
                        if (isExportingSidecar) return@OutlinedButton
                        isExportingSidecar = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                SidecarSyncManager.exportEmreIntelligenceToSidecar(context, item)
                            }
                            isExportingSidecar = false
                            Toast.makeText(
                                context,
                                if (res.isSuccess) "Saved ${res.getOrNull()?.name ?: ".xmp"}" else "Sidecar export failed: ${res.exceptionOrNull()?.message}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    enabled = !isExportingSidecar,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.InsertDriveFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isExportingSidecar) "Saving..." else "Sync .xmp", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onPrivacyShare,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Private Share", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onOpenUndoHistory,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Undo", style = MaterialTheme.typography.labelMedium)
                }
                if (!item.isVideo) {
                    OutlinedButton(
                        onClick = { showSmartRedaction = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Smart Redact", style = MaterialTheme.typography.labelMedium)
                    }
                }
                OutlinedButton(
                    onClick = { showQuickEdit = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (item.isVideo) "Quick Trim" else "Quick Edit", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = { showForensics = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Forensics", style = MaterialTheme.typography.labelMedium)
                }
                if (item.isVideo) {
                    OutlinedButton(
                        onClick = { showTranscript = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.ClosedCaption, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Transcript", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }

    if (showSmartRedaction) {
        SmartRedactionSheet(
            item = item,
            onDismiss = { showSmartRedaction = false },
            onShareRedactedUri = { redactedUri ->
                shareMultipleMediaItems(context, listOf(item.copy(uri = redactedUri.toString())))
            }
        )
    }
    if (showQuickEdit) {
        QuickEditSheet(
            item = item,
            onDismiss = { showQuickEdit = false }
        )
    }
    if (showForensics) {
        MediaForensicsSheet(
            item = item,
            onDismiss = { showForensics = false }
        )
    }
    if (showTranscript) {
        VideoTranscriptSheet(
            item = item,
            onDismiss = { showTranscript = false }
        )
    }
}

@Composable
private fun MetadataBadgePill(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = containerColor
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Full-height Material 3 ModalBottomSheet implementing the Metadata Explorer:
 * namespace filter pills, live tag search, raw/formatted toggle, C2PA banner,
 * provenance conflict callouts, and tap-to-copy values.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetadataExplorerBottomSheet(
    item: MediaItem,
    initialMetadata: UnifiedMediaMetadata,
    onDismiss: () -> Unit,
    onEditClick: () -> Unit
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedNamespace by remember { mutableStateOf<MetadataNamespace?>(null) }
    var showRawKeys by remember { mutableStateOf(false) }

    val availableNamespaces = remember(initialMetadata.allTags) {
        initialMetadata.allTags.map { it.namespace }.distinct()
    }

    val filteredTags = remember(initialMetadata.allTags, searchQuery, selectedNamespace) {
        val q = searchQuery.trim().lowercase()
        initialMetadata.allTags.filter { entry ->
            val nsMatch = selectedNamespace == null || entry.namespace == selectedNamespace
            val qMatch = q.isEmpty() ||
                entry.displayName.lowercase().contains(q) ||
                entry.key.lowercase().contains(q) ||
                entry.rawValue.lowercase().contains(q) ||
                entry.formattedValue.lowercase().contains(q)
            nsMatch && qMatch
        }
    }

    val groupedTags = remember(filteredTags) {
        filteredTags.groupBy { it.namespace }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .padding(horizontal = 16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Metadata Explorer",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${item.name} · ${filteredTags.size} tags",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = showRawKeys,
                        onClick = { showRawKeys = !showRawKeys },
                        label = { Text("Raw", style = MaterialTheme.typography.labelSmall) }
                    )
                    IconButton(onClick = onEditClick) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit metadata")
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search tags, EXIF, XMP, IPTC, codec...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))

            // Namespace pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = selectedNamespace == null,
                    onClick = { selectedNamespace = null },
                    label = { Text("All (${initialMetadata.allTags.size})") }
                )
                for (ns in availableNamespaces) {
                    val count = initialMetadata.allTags.count { it.namespace == ns }
                    FilterChip(
                        selected = selectedNamespace == ns,
                        onClick = { selectedNamespace = if (selectedNamespace == ns) null else ns },
                        label = { Text("${ns.displayName} ($count)") }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Tag list
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                // C2PA Content Credentials card
                if (initialMetadata.c2pa.present && (selectedNamespace == null || selectedNamespace == MetadataNamespace.C2PA)) {
                    item(key = "c2pa_card") {
                        C2paCredentialsCard(initialMetadata.c2pa)
                    }
                }

                // Conflicts card
                if (initialMetadata.conflicts.isNotEmpty() && (selectedNamespace == null || selectedNamespace == MetadataNamespace.PROVENANCE)) {
                    item(key = "conflicts_card") {
                        MetadataConflictsCard(initialMetadata.conflicts)
                    }
                }

                groupedTags.forEach { (namespace, entries) ->
                    item(key = "header_${namespace.name}") {
                        Text(
                            text = namespace.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                        )
                    }
                    items(entries, key = { "${it.namespace}_${it.key}_${it.rawValue.hashCode()}" }) { entry ->
                        MetadataTagRow(
                            entry = entry,
                            showRawKey = showRawKeys,
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText(entry.displayName, entry.rawValue))
                                Toast.makeText(context, "Copied ${entry.displayName}", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun C2paCredentialsCard(c2pa: C2paManifestInfo) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = "Content Credentials (C2PA) · ${c2pa.verificationStatus.label}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (c2pa.claimGenerator.isNotBlank()) {
                Text("Generator: ${c2pa.claimGenerator}", style = MaterialTheme.typography.bodySmall)
            }
            if (c2pa.signerName.isNotBlank()) {
                Text("Signer: ${c2pa.signerName}", style = MaterialTheme.typography.bodySmall)
            }
            if (c2pa.aiGenerated) {
                Text(
                    text = "Disclosed as AI-Generated / Algorithmic Media",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (c2pa.aiTrainingDisallowed) {
                Text(
                    text = "AI training & mining: Not allowed",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
private fun MetadataConflictsCard(conflicts: List<MetadataConflict>) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.ErrorOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = "Metadata Source Conflicts (${conflicts.size})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
            conflicts.forEach { c ->
                Text(
                    text = "${c.fieldName}: ${c.primarySource.displayName} (${c.primaryValue}) vs ${c.conflictingSource.displayName} (${c.conflictingValue})",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun MetadataTagRow(
    entry: MetadataTagEntry,
    showRawKey: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(0.45f)) {
                Text(
                    text = if (showRawKey) entry.key else entry.displayName,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = if (showRawKey) FontFamily.Monospace else FontFamily.Default,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (entry.source != MetadataSource.UNKNOWN) {
                    Text(
                        text = entry.source.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (showRawKey) entry.rawValue else entry.formattedValue,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = if (showRawKey) FontFamily.Monospace else FontFamily.Default,
                modifier = Modifier.weight(0.55f)
            )
        }
    }
}
