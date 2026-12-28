package com.amresalehin.emre.metadata

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.catalog.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior

/**
 * Loads and remembers [UnifiedMediaMetadata] once for the active viewer item so the
 * separated Metadata and Provenance sections share a single extraction pass.
 */
@Composable
fun rememberUnifiedMediaMetadata(item: MediaItem): UnifiedMediaMetadata? {
    val context = LocalContext.current
    val syncVersion by MetadataSyncEvents.version.collectAsState()
    var unified by remember(item.uri) { mutableStateOf<UnifiedMediaMetadata?>(null) }

    LaunchedEffect(item.uri, syncVersion) {
        unified = withContext(Dispatchers.IO) {
            runCatching {
                UnifiedMetadataExtractor.extract(context, item, includeAllTags = true)
            }.getOrNull()
        }
    }
    return unified
}

/**
 * Metadata actions section in ViewerDetailsDrawer's Actions tab.
 * Matches the icon-free titleMedium header and clean pill-row treatment of sibling sections.
 */
@Composable
fun MetadataActionsSection(
    item: MediaItem,
    meta: UnifiedMediaMetadata?,
    onOpenExplorer: (UnifiedMediaMetadata) -> Unit,
    onOpenEditor: (UnifiedMediaMetadata) -> Unit,
    onOpenUndoHistory: () -> Unit,
    onPrivacyShare: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isExportingSidecar by remember(item.uri) { mutableStateOf(false) }
    val copiedSnapshot by MetadataClipboard.snapshot.collectAsState()
    var showPasteSheet by remember(item.uri) { mutableStateOf(false) }
    val isCopiedSource = copiedSnapshot?.sourceUri == item.uri

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("viewer_metadata_actions_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Metadata",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (meta != null) {
                Text(
                    text = "${meta.allTags.size} tags",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MetadataActionPill(
                label = "Explorer",
                tag = "metadata_action_explorer",
                icon = Icons.Default.Explore,
                enabled = meta != null,
                onClick = { meta?.let(onOpenExplorer) }
            )
            MetadataActionPill(
                label = "Edit",
                tag = "metadata_action_edit",
                icon = Icons.Outlined.Edit,
                enabled = meta != null,
                onClick = { meta?.let(onOpenEditor) }
            )
            MetadataActionPill(
                label = if (isCopiedSource) "Copied" else "Copy",
                tag = "metadata_action_copy",
                icon = if (isCopiedSource) Icons.Default.Check else Icons.Default.ContentCopy,
                enabled = meta != null,
                onClick = {
                    meta?.let {
                        MetadataClipboard.copy(
                            sourceUri = item.uri,
                            sourceName = item.name,
                            metadata = it
                        )
                        Toast.makeText(context, "Copied metadata from ${item.name}", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            if (copiedSnapshot != null) {
                MetadataActionPill(
                    label = "Paste",
                    tag = "metadata_action_paste",
                    icon = Icons.Default.ContentPaste,
                    enabled = !isCopiedSource,
                    onClick = { showPasteSheet = true }
                )
            }
            MetadataActionPill(
                label = if (isExportingSidecar) "Saving..." else "Sync .xmp",
                tag = "metadata_action_sync_xmp",
                icon = Icons.Default.InsertDriveFile,
                enabled = !isExportingSidecar,
                onClick = {
                    if (isExportingSidecar) return@MetadataActionPill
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
                }
            )
            MetadataActionPill(
                label = "Private Share",
                tag = "metadata_action_privacy_share",
                icon = Icons.Default.Shield,
                enabled = true,
                onClick = onPrivacyShare
            )
            MetadataActionPill(
                label = "Undo",
                tag = "metadata_action_undo",
                icon = Icons.Default.History,
                enabled = true,
                onClick = onOpenUndoHistory
            )
        }
    }

    val activeSnapshot = copiedSnapshot
    if (showPasteSheet && activeSnapshot != null) {
        MetadataPasteBottomSheet(
            targetItem = item,
            snapshot = activeSnapshot,
            onDismiss = { showPasteSheet = false }
        )
    }
}

/**
 * Provenance section in ViewerDetailsDrawer's Actions tab, separated from Metadata actions.
 * Matches the icon-free titleMedium header and clean pill treatment of sibling sections.
 */
fun hasProvenanceSignals(meta: UnifiedMediaMetadata?): Boolean =
    meta != null && (
        meta.captureDateSource != MetadataSource.UNKNOWN ||
            meta.c2pa.present ||
            meta.hasSidecarXmp ||
            meta.hasTakeoutJson ||
            meta.video?.isHdr == true ||
            meta.computational.isUltraHdr ||
            meta.computational.isMotionPhoto ||
            meta.hasConflict
        )

fun resolveProvenanceInitialNamespace(meta: UnifiedMediaMetadata): MetadataNamespace? = when {
    meta.hasConflict || meta.allTags.any { it.namespace == MetadataNamespace.PROVENANCE } -> MetadataNamespace.PROVENANCE
    meta.c2pa.present -> MetadataNamespace.C2PA
    meta.hasSidecarXmp || meta.hasTakeoutJson -> MetadataNamespace.SIDECAR
    meta.computational.isUltraHdr || meta.computational.isMotionPhoto -> MetadataNamespace.COMPUTATIONAL
    meta.video?.isHdr == true -> MetadataNamespace.VIDEO
    else -> null
}

@Composable
fun ProvenanceActionsSection(
    meta: UnifiedMediaMetadata?,
    onOpenProvenanceExplorer: ((UnifiedMediaMetadata) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (!hasProvenanceSignals(meta) || meta == null) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("viewer_provenance_actions_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Provenance",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (onOpenProvenanceExplorer != null) {
                Text(
                    text = "Inspect",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onOpenProvenanceExplorer(meta) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (meta.captureDateSource != MetadataSource.UNKNOWN) {
                MetadataBadgePill(
                    text = "Date: ${meta.captureDateSource.displayName}",
                    onClick = onOpenProvenanceExplorer?.let { { it(meta) } }
                )
            }
            if (meta.c2pa.present) {
                MetadataBadgePill(
                    text = if (meta.c2pa.aiGenerated) "C2PA · AI" else "C2PA Verified",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = onOpenProvenanceExplorer?.let { { it(meta) } }
                )
            }
            if (meta.hasSidecarXmp) {
                MetadataBadgePill(
                    text = ".xmp Sidecar",
                    onClick = onOpenProvenanceExplorer?.let { { it(meta) } }
                )
            }
            if (meta.hasTakeoutJson) {
                MetadataBadgePill(
                    text = "Takeout JSON",
                    onClick = onOpenProvenanceExplorer?.let { { it(meta) } }
                )
            }
            if (meta.video?.isHdr == true) {
                MetadataBadgePill(
                    text = meta.video.hdrFormat,
                    onClick = onOpenProvenanceExplorer?.let { { it(meta) } }
                )
            }
            if (meta.computational.isUltraHdr) {
                MetadataBadgePill(
                    text = "Ultra HDR",
                    onClick = onOpenProvenanceExplorer?.let { { it(meta) } }
                )
            }
            if (meta.computational.isMotionPhoto) {
                MetadataBadgePill(
                    text = "Motion Photo",
                    onClick = onOpenProvenanceExplorer?.let { { it(meta) } }
                )
            }
            if (meta.hasConflict) {
                MetadataBadgePill(
                    text = "${meta.conflicts.size} Conflict${if (meta.conflicts.size > 1) "s" else ""}",
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    onClick = onOpenProvenanceExplorer?.let { { it(meta) } }
                )
            }
        }
    }
}

@Composable
private fun MetadataActionPill(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String? = null
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
private fun MetadataBadgePill(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier
            .clip(CircleShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp).basicMarquee(iterations = Int.MAX_VALUE),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            softWrap = false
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
    onEditClick: () -> Unit,
    initialNamespace: MetadataNamespace? = null
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedNamespace by remember(initialNamespace) { mutableStateOf<MetadataNamespace?>(initialNamespace) }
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
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = showRawKeys,
                        onClick = { showRawKeys = !showRawKeys },
                        label = { Text("Raw", style = MaterialTheme.typography.labelSmall) }
                    )
                    IconButton(onClick = onEditClick) {
                        Icon(Icons.Outlined.Edit, contentDescription = "Edit metadata")
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Search bar
            MetadataTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search tags, EXIF, XMP, IPTC, codec...") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))

            // Namespace pills
            CenteredScrollablePillRow(spacing = 6.dp) {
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
                        label = { Text("${ns.displayName} ($count)", maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Tag list
            LazyColumn(
                flingBehavior = rememberGalleryFlingBehavior(),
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
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp).basicMarquee(iterations = Int.MAX_VALUE),
                            maxLines = 1,
                            softWrap = false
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                if (entry.source != MetadataSource.UNKNOWN) {
                    Text(
                        text = entry.source.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
