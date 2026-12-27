package com.amresalehin.emregallery.studio.metadata

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.map.TimelineGeotagSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emregallery.core.media.ThumbnailUtils
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior

@Composable
fun MetadataSettingsScreen(
    media: List<MediaItem> = emptyList(),
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val syncVersion by MetadataSyncEvents.version.collectAsState()

    val mediaByUri = remember(media) { media.associateBy { it.uri } }

    var activeTab by remember { mutableIntStateOf(0) } // 0 = Edit, 1 = CLI, 2 = History, 3 = Settings
    var editorSubTab by remember { mutableIntStateOf(0) } // 0 = Details & GPS, 1 = Camera & Exposure, 2 = Raw Tags
    var cliSubTab by remember { mutableIntStateOf(0) } // 0..6 = EXIFTOOL_WORKBENCH_TABS

    var writeMode by remember { mutableStateOf(SidecarSyncManager.getDefaultWriteMode(context)) }
    var autoSidecar by remember { mutableStateOf(SidecarSyncManager.isAutoSidecarEnabled(context)) }
    var namingStyle by remember { mutableStateOf(SidecarSyncManager.getSidecarNamingStyle(context)) }
    var scrubOnShare by remember { mutableStateOf(SidecarSyncManager.isScrubOnShareDefault(context)) }

    var audit by remember { mutableStateOf<UnifiedMetadataStore.MetadataAuditSummary?>(null) }
    var isAuditing by remember { mutableStateOf(true) }
    var auditJob by remember { mutableStateOf<Job?>(null) }

    var selectedItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var activeSingleMetadata by remember { mutableStateOf<UnifiedMediaMetadata?>(null) }
    var isLoadingMetadata by remember { mutableStateOf(false) }

    var showMediaPicker by remember { mutableStateOf(false) }
    var showFullEditorSheet by remember { mutableStateOf(false) }
    var showClearHistoryConfirm by remember { mutableStateOf(false) }
    var revertingBatchId by remember { mutableStateOf<String?>(null) }
    var editingRawTag by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }
    var pendingC2paPatch by remember { mutableStateOf<MetadataEditPatch?>(null) }
    var isSavingEditor by remember { mutableStateOf(false) }

    var recentBatches by remember { mutableStateOf<List<MetadataUndoBatchSummary>>(emptyList()) }

    // Keep any already-selected items in sync when the media list refreshes
    LaunchedEffect(media) {
        if (selectedItems.isNotEmpty()) {
            selectedItems = selectedItems.mapNotNull { mediaByUri[it.uri] }
        }
    }

    fun refreshAuditAndHistory() {
        auditJob?.cancel()
        auditJob = scope.launch {
            isAuditing = true
            try {
                val (a, h) = withContext(Dispatchers.IO) {
                    val store = UnifiedMetadataStore.getInstance(context)
                    val undo = MetadataUndoStore.getInstance(context)
                    store.computeAuditSummary() to undo.listRecentBatches(100)
                }
                audit = a
                recentBatches = h
            } catch (e: CancellationException) {
                throw e
            } finally {
                isAuditing = false
            }
        }
    }

    fun selectBucket(bucket: UnifiedMetadataStore.AuditFilterBucket) {
        scope.launch {
            val uris = withContext(Dispatchers.IO) {
                UnifiedMetadataStore.getInstance(context).queryUrisForAuditBucket(bucket)
            }
            val matched = uris.mapNotNull { mediaByUri[it] }
            if (matched.isEmpty()) {
                Toast.makeText(context, "No matching items for ${bucket.label}", Toast.LENGTH_SHORT).show()
            } else {
                selectedItems = matched
                activeTab = 0
                Toast.makeText(context, "Loaded ${matched.size} item(s): ${bucket.label}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(syncVersion) {
        refreshAuditAndHistory()
    }

    // Load full unified metadata for the primary selected item
    val primaryItem = selectedItems.firstOrNull()
    LaunchedEffect(primaryItem?.uri, syncVersion) {
        if (primaryItem == null) {
            activeSingleMetadata = null
            isLoadingMetadata = false
        } else {
            isLoadingMetadata = true
            activeSingleMetadata = withContext(Dispatchers.IO) {
                runCatching {
                    val base = UnifiedMetadataExtractor.extract(context, primaryItem, includeAllTags = true)
                    val realTags = RealExifToolBridge.inspectTags(context, primaryItem)
                    if (!realTags.isNullOrEmpty()) base.copy(allTags = realTags) else base
                }.getOrNull()
            }
            isLoadingMetadata = false
        }
    }

    fun applyEditorPatch(patch: MetadataEditPatch) {
        if (isSavingEditor || selectedItems.isEmpty()) return
        if (!patch.hasAnyChange) {
            Toast.makeText(context, "No changes to apply", Toast.LENGTH_SHORT).show()
            return
        }
        isSavingEditor = true
        scope.launch {
            if (selectedItems.size > 1) {
                val res = BulkMetadataEditor.applyBulkPatch(context, selectedItems, patch)
                isSavingEditor = false
                val msg = buildString {
                    append("Updated ${res.succeeded}/${res.totalItems}")
                    if (res.c2paSkipped > 0) append(" · ${res.c2paSkipped} C2PA skipped")
                    if (res.failed > 0) append(" · ${res.failed} failed")
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                refreshAuditAndHistory()
            } else {
                val target = selectedItems.first()
                val batchId = MetadataUndoStore.getInstance(context).newBatchId()
                val summary = MetadataWriteEngine.summarizePatch(patch)
                val outcome = withContext(Dispatchers.IO) {
                    MetadataWriteEngine.applyEdit(context, target, patch, batchId, summary)
                }
                isSavingEditor = false
                when (outcome) {
                    is MetadataWriteOutcome.Success -> {
                        Toast.makeText(context, "Saved: $summary", Toast.LENGTH_SHORT).show()
                        refreshAuditAndHistory()
                    }
                    is MetadataWriteOutcome.NeedsC2paConfirmation -> {
                        pendingC2paPatch = patch
                    }
                    is MetadataWriteOutcome.NeedsScopedStoragePermission -> {
                        Toast.makeText(
                            context,
                            "Grant All Files Access in Settings to write embedded metadata directly",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    is MetadataWriteOutcome.Failure -> {
                        Toast.makeText(context, outcome.reason, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val cardBorder = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    val historyDateFormat = remember { SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH) }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("metadata_settings_screen")
    ) {
        val hasFloatingSubTabs = activeTab == 0 || activeTab == 1
        LazyColumn(
            flingBehavior = rememberGalleryFlingBehavior(),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + if (hasFloatingSubTabs) 120.dp else 68.dp,
                bottom = 100.dp + navBottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Target Selection Bar (shown on Edit and CLI tabs only once items are selected)
            if ((activeTab == 0 || activeTab == 1) && selectedItems.isNotEmpty()) {
                item(key = "target_selector") {
                    TargetMediaSelectionCard(
                        selectedItems = selectedItems,
                        totalLibraryCount = media.size,
                        cardBorder = cardBorder,
                        onPickClick = { showMediaPicker = true },
                        onClearClick = { selectedItems = emptyList() }
                    )
                }
            }

            when (activeTab) {
                // ──────────────────────────────────────────────────────────────
                // TAB 0: METADATA EDITOR (Details & GPS / Camera & Exposure / Raw Tags)
                // ──────────────────────────────────────────────────────────────
                0 -> {
                    if (selectedItems.isEmpty()) {
                        item(key = "empty_selection_edit") {
                            MetadataEmptySelectionCard(
                                message = "Select one or more photos or videos to inspect and edit metadata.",
                                hasMedia = media.isNotEmpty(),
                                cardBorder = cardBorder,
                                onPickClick = { showMediaPicker = true }
                            )
                        }
                    } else {
                        when (editorSubTab) {
                            0 -> item(key = "quick_edit_${primaryItem?.uri}_${selectedItems.size}_$syncVersion") {
                                QuickDetailsEditorCard(
                                    selectedItems = selectedItems,
                                    meta = if (selectedItems.size == 1) activeSingleMetadata else null,
                                    writeMode = writeMode,
                                    cardBorder = cardBorder,
                                    isSaving = isSavingEditor,
                                    onOpenMapAndDateSheet = { showFullEditorSheet = true },
                                    onApplyPatch = { applyEditorPatch(it) }
                                )
                            }

                            1 -> item(key = "camera_edit_${primaryItem?.uri}_${selectedItems.size}_$syncVersion") {
                                CameraAndExposureEditorCard(
                                    isBulk = selectedItems.size > 1,
                                    meta = if (selectedItems.size == 1) activeSingleMetadata else null,
                                    writeMode = writeMode,
                                    cardBorder = cardBorder,
                                    isSaving = isSavingEditor,
                                    onApplyPatch = { applyEditorPatch(it) }
                                )
                            }

                            2 -> item(key = "raw_tags_inspector_${primaryItem?.uri}_$syncVersion") {
                                RawTagInspectorCard(
                                    item = primaryItem,
                                    meta = activeSingleMetadata,
                                    isLoading = isLoadingMetadata,
                                    cardBorder = cardBorder,
                                    onAddTagClick = { editingRawTag = Triple("", "", false) },
                                    onEditTagClick = { entry ->
                                        val isXmp = entry.namespace == MetadataNamespace.XMP || entry.key.contains(':')
                                        editingRawTag = Triple(entry.key, entry.rawValue, isXmp)
                                    }
                                )
                            }
                        }
                    }
                }

                // ──────────────────────────────────────────────────────────────
                // TAB 1: EXIFTOOL WORKBENCH (matches Edit screen media picker)
                // ──────────────────────────────────────────────────────────────
                1 -> {
                    if (selectedItems.isEmpty()) {
                        item(key = "empty_selection_cli") {
                            MetadataEmptySelectionCard(
                                message = "Select one or more photos or videos to run ExifTool commands and batch tools.",
                                hasMedia = media.isNotEmpty(),
                                cardBorder = cardBorder,
                                onPickClick = { showMediaPicker = true }
                            )
                        }
                    } else {
                        item(key = "exiftool_workbench") {
                            ExifToolWorkbenchSection(
                                activeTool = cliSubTab,
                                allMedia = media,
                                selectedItems = selectedItems,
                                writeMode = writeMode,
                                cardBorder = cardBorder,
                                onOperationCompleted = { refreshAuditAndHistory() }
                            )
                        }
                    }
                }

                // ──────────────────────────────────────────────────────────────
                // TAB 2: EDIT HISTORY (Dedicated Bottom Bar Screen)
                // ──────────────────────────────────────────────────────────────
                2 -> {
                    if (recentBatches.isEmpty()) {
                        item(key = "history_empty") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = cardBorder
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(28.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        Icons.Default.History,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Text(
                                        text = "No metadata edits recorded yet.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        items(recentBatches, key = { it.batchId }) { batch ->
                            val isReverting = revertingBatchId == batch.batchId
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = cardBorder
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = batch.summary,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${batch.itemCount} item(s) · ${historyDateFormat.format(Date(batch.createdAtMillis))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    FilledTonalButton(
                                        enabled = revertingBatchId == null,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        onClick = {
                                            revertingBatchId = batch.batchId
                                            scope.launch {
                                                val count = withContext(Dispatchers.IO) {
                                                    MetadataWriteEngine.revertBatch(context, batch.batchId, mediaByUri)
                                                }
                                                revertingBatchId = null
                                                Toast.makeText(context, "Reverted $count item(s)", Toast.LENGTH_SHORT).show()
                                                refreshAuditAndHistory()
                                            }
                                        }
                                    ) {
                                        if (isReverting) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Icon(
                                                Icons.Outlined.Restore,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("Revert")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ──────────────────────────────────────────────────────────────
                // TAB 3: SETTINGS & AUDIT
                // ──────────────────────────────────────────────────────────────
                3 -> {
                    // Write Strategy & Sidecars Card
                    item(key = "metadata_write_strategy") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = cardBorder
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    text = "Default Write Strategy",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                CenteredScrollablePillRow(spacing = 8.dp) {
                                    MetadataWriteMode.entries.forEach { mode ->
                                        val selected = writeMode == mode
                                        val label = when (mode) {
                                            MetadataWriteMode.AUTO -> "Smart"
                                            MetadataWriteMode.EMBEDDED_ONLY -> "Embedded"
                                            MetadataWriteMode.SIDECAR_ONLY -> ".xmp"
                                            MetadataWriteMode.BOTH -> "Both"
                                        }
                                        MetadataChoicePill(
                                            label = label,
                                            selected = selected,
                                            onClick = {
                                                writeMode = mode
                                                SidecarSyncManager.setDefaultWriteMode(context, mode)
                                            }
                                        )
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Auto-write .xmp sidecars",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 12.dp)
                                    )
                                    Switch(
                                        checked = autoSidecar,
                                        onCheckedChange = {
                                            autoSidecar = it
                                            SidecarSyncManager.setAutoSidecarEnabled(context, it)
                                        }
                                    )
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Sidecar Naming Convention",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    CenteredScrollablePillRow(spacing = 8.dp) {
                                        SidecarSyncManager.SidecarNamingStyle.entries.forEach { style ->
                                            val selected = namingStyle == style
                                            val label = if (style == SidecarSyncManager.SidecarNamingStyle.BASE_XMP) {
                                                "IMG.xmp"
                                            } else {
                                                "IMG.jpg.xmp"
                                            }
                                            MetadataChoicePill(
                                                label = label,
                                                selected = selected,
                                                onClick = {
                                                    namingStyle = style
                                                    SidecarSyncManager.setSidecarNamingStyle(context, style)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Timeline Geotagging Defaults Card
                    item(key = "metadata_timeline_geotagging") {
                        LaunchedEffect(context) {
                            TimelineGeotagSettings.ensureLoaded(context)
                        }
                        val timelinePrefs by TimelineGeotagSettings.state.collectAsState()
                        val accuracyOptions = remember {
                            listOf(
                                50.0 to "50m",
                                250.0 to "250m",
                                500.0 to "500m",
                                1000.0 to "1 km"
                            )
                        }
                        val targetOptions = remember {
                            listOf(
                                "MAP_ONLY" to "Map",
                                "SIDECAR_ONLY" to ".xmp",
                                "SMART_AUTO" to "Smart",
                                "EMBEDDED_ONLY" to "Embedded"
                            )
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = cardBorder
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    text = "Timeline Geotagging",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Max Accuracy",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    CenteredScrollablePillRow(spacing = 8.dp) {
                                        accuracyOptions.forEach { (meters, label) ->
                                            MetadataChoicePill(
                                                label = label,
                                                selected = kotlin.math.abs(timelinePrefs.maxAccuracyMeters - meters) < 1.0,
                                                onClick = {
                                                    TimelineGeotagSettings.setMaxAccuracyMeters(context, meters)
                                                }
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Default Target",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    CenteredScrollablePillRow(spacing = 8.dp) {
                                        targetOptions.forEach { (key, label) ->
                                            MetadataChoicePill(
                                                label = label,
                                                selected = timelinePrefs.applyTargetKey == key,
                                                onClick = {
                                                    TimelineGeotagSettings.setApplyTargetKey(context, key)
                                                }
                                            )
                                        }
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "File time fallback",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 12.dp)
                                    )
                                    Switch(
                                        checked = timelinePrefs.useFileTimeFallback,
                                        onCheckedChange = {
                                            TimelineGeotagSettings.setUseFileTimeFallback(context, it)
                                        }
                                    )
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Boundary extrapolation",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 12.dp)
                                    )
                                    Switch(
                                        checked = timelinePrefs.allowBoundaryExtrapolation,
                                        onCheckedChange = {
                                            TimelineGeotagSettings.setAllowBoundaryExtrapolation(context, it)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Share & Privacy Card
                    item(key = "metadata_privacy") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = cardBorder
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Privacy-scrub on Share",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp)
                                )
                                Switch(
                                    checked = scrubOnShare,
                                    onCheckedChange = {
                                        scrubOnShare = it
                                        SidecarSyncManager.setScrubOnShareDefault(context, it)
                                    }
                                )
                            }
                        }
                    }

                    // Library Metadata Audit Card (tappable rows jump into Editor!)
                    item(key = "metadata_audit") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = cardBorder
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Library Metadata Audit",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                val currentAudit = audit
                                if (currentAudit == null) {
                                    Text(
                                        text = if (isAuditing) "Scanning indexed metadata…" else "No metadata audit available yet.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    MetadataAuditMetricRow("Indexed items", currentAudit.totalScanned.toString()) {
                                        selectBucket(UnifiedMetadataStore.AuditFilterBucket.ALL_INDEXED)
                                    }
                                    MetadataAuditMetricRow("Missing capture date", currentAudit.missingCaptureDateCount.toString()) {
                                        selectBucket(UnifiedMetadataStore.AuditFilterBucket.MISSING_DATE)
                                    }
                                    MetadataAuditMetricRow("With GPS location", currentAudit.withGpsCount.toString()) {
                                        selectBucket(UnifiedMetadataStore.AuditFilterBucket.WITH_GPS)
                                    }
                                    MetadataAuditMetricRow("HDR videos", currentAudit.hdrVideoCount.toString()) {
                                        selectBucket(UnifiedMetadataStore.AuditFilterBucket.HDR_VIDEOS)
                                    }
                                    MetadataAuditMetricRow("C2PA credentials", currentAudit.withC2paCount.toString()) {
                                        selectBucket(UnifiedMetadataStore.AuditFilterBucket.WITH_C2PA)
                                    }
                                    MetadataAuditMetricRow(".xmp sidecars", currentAudit.withSidecarCount.toString()) {
                                        selectBucket(UnifiedMetadataStore.AuditFilterBucket.WITH_SIDECAR)
                                    }
                                    MetadataAuditMetricRow("Takeout JSON", currentAudit.withTakeoutCount.toString()) {
                                        selectBucket(UnifiedMetadataStore.AuditFilterBucket.WITH_TAKEOUT)
                                    }
                                    MetadataAuditMetricRow(
                                        label = "Metadata conflicts",
                                        value = currentAudit.conflictCount.toString(),
                                        highlightError = currentAudit.conflictCount > 0
                                    ) {
                                        selectBucket(UnifiedMetadataStore.AuditFilterBucket.CONFLICTS)
                                    }
                                }
                            }
                        }
                    }

                }
            }
        }

        // Floating Top Bar + Dedicated Floating Tab Switcher Row below it
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onBack,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = cardBorder,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    border = cardBorder
                ) {
                    Text(
                        text = "Metadata",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }

                if (activeTab == 2 || activeTab == 3) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (activeTab == 2 && recentBatches.isNotEmpty()) {
                            Surface(
                                onClick = { showClearHistoryConfirm = true },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                                tonalElevation = 6.dp,
                                shadowElevation = 8.dp,
                                border = cardBorder,
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.DeleteSweep,
                                        contentDescription = "Clear edit history",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = { if (!isAuditing) refreshAuditAndHistory() },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            tonalElevation = 6.dp,
                            shadowElevation = 8.dp,
                            border = cardBorder,
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Outlined.Refresh,
                                    contentDescription = if (activeTab == 2) "Refresh history" else "Refresh metadata audit",
                                    tint = if (!isAuditing) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.size(44.dp))
                }
            }

            if (hasFloatingSubTabs) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    when (activeTab) {
                        0 -> {
                            val subTabs = listOf(
                                "Details & GPS",
                                "Camera & Exposure",
                                activeSingleMetadata?.let { "Raw Tags (${it.allTags.size})" } ?: "Raw Tags"
                            )
                            MetadataFloatingTabPillBar(
                                tabs = subTabs,
                                selectedIndex = editorSubTab,
                                onSelect = { editorSubTab = it },
                                cardBorder = cardBorder,
                                modifier = Modifier.testTag("metadata_edit_tab_switcher")
                            )
                        }

                        1 -> {
                            MetadataFloatingTabPillBar(
                                tabs = EXIFTOOL_WORKBENCH_TABS,
                                selectedIndex = cliSubTab,
                                onSelect = { cliSubTab = it },
                                cardBorder = cardBorder,
                                modifier = Modifier.testTag("metadata_cli_tab_switcher")
                            )
                        }
                    }
                }
            }
        }

        // Floating Bottom Navigation Bar (Edit / CLI / History / Settings)
        MetadataBottomNavigationBar(
            activeTab = activeTab,
            onSelectTab = { activeTab = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }

    // Media Picker Sheet
    if (showMediaPicker) {
        MetadataMediaPickerSheet(
            allMedia = media,
            initialSelectedUris = selectedItems.map { it.uri }.toSet(),
            singleSelect = false,
            title = "Select Target Media",
            onDismiss = { showMediaPicker = false },
            onConfirm = { picked ->
                selectedItems = picked
                showMediaPicker = false
            }
        )
    }

    // Full Date/Time + OSMDroid Map GPS Sheet
    if (showFullEditorSheet && selectedItems.isNotEmpty()) {
        MetadataEditorBottomSheet(
            items = selectedItems,
            initialMetadata = if (selectedItems.size == 1) activeSingleMetadata else null,
            onDismiss = { showFullEditorSheet = false },
            onApplied = { _, summary ->
                Toast.makeText(context, "Saved: $summary", Toast.LENGTH_SHORT).show()
                refreshAuditAndHistory()
            }
        )
    }

    // Clear History Confirmation Dialog
    if (showClearHistoryConfirm) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirm = false },
            icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
            title = { Text("Clear Edit History?") },
            text = {
                Text(
                    "This removes all saved undo snapshots. Previously applied metadata edits will remain on your files."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearHistoryConfirm = false
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                MetadataUndoStore.getInstance(context).clearAll()
                            }
                            Toast.makeText(context, "Metadata edit history cleared", Toast.LENGTH_SHORT).show()
                            refreshAuditAndHistory()
                        }
                    }
                ) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Raw EXIF/XMP Tag Add/Edit Dialog
    editingRawTag?.let { (initialKey, initialVal, isXmpDefault) ->
        RawTagEditDialog(
            initialKey = initialKey,
            initialValue = initialVal,
            isXmpDefault = isXmpDefault,
            onDismiss = { editingRawTag = null },
            onSave = { key, value, isXmp ->
                editingRawTag = null
                if (RealExifToolBridge.isAvailable(context) && writeMode != MetadataWriteMode.SIDECAR_ONLY && selectedItems.isNotEmpty()) {
                    val arg = if (value == null) "-$key=" else "-$key=$value"
                    scope.launch {
                        val res = RealExifToolBridge.executeCliOnItems(context, selectedItems, listOf(arg))
                        Toast.makeText(
                            context,
                            if (res.isSuccess) "Updated $key" else "ExifTool error: ${res.stderr.ifBlank { res.exitCode.toString() }}",
                            Toast.LENGTH_SHORT
                        ).show()
                        refreshAuditAndHistory()
                    }
                } else {
                    val patch = if (isXmp) {
                        MetadataEditPatch(rawXmpProperties = mapOf(key to value), writeMode = writeMode)
                    } else {
                        val canonical = ExifToolEngine.resolveCanonicalExifKey(key)
                        MetadataEditPatch(rawExifTags = mapOf(canonical to value), writeMode = writeMode)
                    }
                    applyEditorPatch(patch)
                }
            }
        )
    }

    // C2PA Tamper Guard Confirmation
    pendingC2paPatch?.let { patch ->
        AlertDialog(
            onDismissRequest = { pendingC2paPatch = null },
            icon = { Icon(Icons.Default.Shield, contentDescription = null) },
            title = { Text("C2PA Content Credentials Detected") },
            text = {
                Text(
                    "Modifying embedded EXIF/XMP will invalidate this file's cryptographic C2PA signature. " +
                        "Write to a companion .xmp sidecar instead?"
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingC2paPatch = null
                    applyEditorPatch(patch.copy(writeMode = MetadataWriteMode.SIDECAR_ONLY))
                }) {
                    Text("Use .xmp Sidecar")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingC2paPatch = null
                    applyEditorPatch(patch.copy(allowC2paOverride = true))
                }) {
                    Text("Overwrite Anyway")
                }
            }
        )
    }
}

@Composable
private fun MetadataFloatingTabPillBar(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    cardBorder: BorderStroke,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
    ) {
        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxSize(),
            rowModifier = Modifier.fillMaxHeight(),
            spacing = 4.dp,
            contentPadding = PaddingValues(3.dp),
            outlinedRow = false
        ) {
            tabs.forEachIndexed { idx, label ->
                val selected = selectedIndex == idx
                Surface(
                    onClick = { onSelect(idx) },
                    shape = CircleShape,
                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.inverseOnSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataEmptySelectionCard(
    message: String,
    hasMedia: Boolean,
    cardBorder: BorderStroke,
    onPickClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onPickClick, enabled = hasMedia) {
                Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Pick Media")
            }
        }
    }
}

@Composable
private fun TargetMediaSelectionCard(
    selectedItems: List<MediaItem>,
    totalLibraryCount: Int,
    cardBorder: BorderStroke,
    onPickClick: () -> Unit,
    onClearClick: () -> Unit
) {
    val context = LocalContext.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (selectedItems.isNotEmpty()) {
                        selectedItems.take(4).forEach { item ->
                            AsyncImage(
                                model = ThumbnailUtils.buildThumbnailRequest(
                                    context = context,
                                    uri = item.uri,
                                    widthPx = 160,
                                    heightPx = 160
                                ),
                                contentDescription = item.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (selectedItems.size == 1) selectedItems.first().name else "${selectedItems.size} items selected",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            if (selectedItems.size == 1) {
                                Text(
                                    text = selectedItems.first().relativePath.trim('/').ifBlank { "Storage" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    } else {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(20.dp))
                        Text(
                            text = "No target selected ($totalLibraryCount in library)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (selectedItems.isNotEmpty()) {
                        IconButton(onClick = onClearClick, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear selection", modifier = Modifier.size(18.dp))
                        }
                    }
                    FilledTonalButton(
                        onClick = onPickClick,
                        enabled = totalLibraryCount > 0,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Pick")
                    }
                }
            }

        }
    }
}

@Composable
private fun QuickDetailsEditorCard(
    selectedItems: List<MediaItem>,
    meta: UnifiedMediaMetadata?,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    isSaving: Boolean,
    onOpenMapAndDateSheet: () -> Unit,
    onApplyPatch: (MetadataEditPatch) -> Unit
) {
    val context = LocalContext.current
    val isBulk = selectedItems.size > 1
    val presets = remember { MetadataPresetStore.loadPresets(context) }

    var title by remember(meta) { mutableStateOf(if (!isBulk) meta?.title.orEmpty() else "") }
    var description by remember(meta) { mutableStateOf(if (!isBulk) meta?.description.orEmpty() else "") }
    var author by remember(meta) { mutableStateOf(if (!isBulk) meta?.author.orEmpty() else "") }
    var copyright by remember(meta) { mutableStateOf(if (!isBulk) meta?.copyright.orEmpty() else "") }
    var keywordsText by remember(meta) { mutableStateOf(if (!isBulk) meta?.keywords?.joinToString(", ").orEmpty() else "") }
    var rating by remember(meta) { mutableStateOf(if (!isBulk) meta?.rating else null) }
    var label by remember(meta) { mutableStateOf(if (!isBulk) meta?.label.orEmpty() else "") }
    var city by remember(meta) { mutableStateOf(if (!isBulk) meta?.city.orEmpty() else "") }
    var state by remember(meta) { mutableStateOf(if (!isBulk) meta?.state.orEmpty() else "") }
    var country by remember(meta) { mutableStateOf(if (!isBulk) meta?.country.orEmpty() else "") }
    var dateText by remember(meta) {
        mutableStateOf(
            if (!isBulk && meta?.captureDateMillis != null) {
                ExifToolEngine.formatExifDate(meta.captureDateMillis, meta.offsetTimeOriginal)
            } else ""
        )
    }
    var offsetText by remember(meta) { mutableStateOf(if (!isBulk) meta?.offsetTimeOriginal.orEmpty() else "") }
    var latText by remember(meta) { mutableStateOf(if (!isBulk) meta?.latitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty() else "") }
    var lonText by remember(meta) { mutableStateOf(if (!isBulk) meta?.longitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty() else "") }
    var altText by remember(meta) { mutableStateOf(if (!isBulk) meta?.altitudeMeters?.let { String.format(Locale.US, "%.1f", it) }.orEmpty() else "") }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isBulk) "Bulk Edit (${selectedItems.size})" else "Edit Metadata",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FilledTonalButton(
                    onClick = onOpenMapAndDateSheet,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Map & Shift")
                }
            }

            if (presets.isNotEmpty()) {
                CenteredScrollablePillRow(spacing = 6.dp) {
                    presets.forEach { preset ->
                        MetadataChoicePill(
                            label = preset.name,
                            selected = false,
                            onClick = {
                                if (preset.author.isNotBlank()) author = preset.author
                                if (preset.copyright.isNotBlank()) copyright = preset.copyright
                                if (preset.label.isNotBlank()) label = preset.label
                                if (preset.rating != null) rating = preset.rating
                                if (preset.keywords.isNotEmpty()) keywordsText = preset.keywords.joinToString(", ")
                            }
                        )
                    }
                }
            }

            MetadataTextField(value = title, onValueChange = { title = it }, label = { Text("Title / DocumentName") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            MetadataTextField(value = description, onValueChange = { description = it }, label = { Text("Description / Caption") }, minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTextField(value = author, onValueChange = { author = it }, label = { Text("Artist / Author") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = copyright, onValueChange = { copyright = it }, label = { Text("Copyright") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            MetadataTextField(
                value = keywordsText,
                onValueChange = { keywordsText = it },
                label = { Text(if (isBulk) "Add Keywords (comma-separated)" else "Keywords (comma-separated)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Rating", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 6.dp))
                (1..5).forEach { star ->
                    IconButton(onClick = { rating = if (rating == star) null else star }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = "$star stars",
                            tint = if ((rating ?: 0) >= star) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                }
            }

            CenteredScrollablePillRow(spacing = 6.dp) {
                listOf("", "Red", "Yellow", "Green", "Blue", "Purple").forEach { lbl ->
                    MetadataChoicePill(lbl.ifBlank { "No label" }, label.equals(lbl, ignoreCase = true), { label = lbl })
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("DateTimeOriginal") },
                    placeholder = { Text("YYYY:MM:DD HH:MM:SS") },
                    singleLine = true,
                    modifier = Modifier.weight(1.4f)
                )
                MetadataTextField(
                    value = offsetText,
                    onValueChange = { offsetText = it },
                    label = { Text("Offset") },
                    placeholder = { Text("+05:30") },
                    singleLine = true,
                    modifier = Modifier.weight(0.7f)
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTextField(value = latText, onValueChange = { latText = it }, label = { Text("Latitude") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = lonText, onValueChange = { lonText = it }, label = { Text("Longitude") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = altText, onValueChange = { altText = it }, label = { Text("Alt (m)") }, singleLine = true, modifier = Modifier.weight(0.75f))
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTextField(value = city, onValueChange = { city = it }, label = { Text("City") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = state, onValueChange = { state = it }, label = { Text("State") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = country, onValueChange = { country = it }, label = { Text("Country") }, singleLine = true, modifier = Modifier.weight(1f))
            }

            Button(
                onClick = {
                    val kwList = keywordsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    val parsedDate = ExifToolEngine.parseDateInput(dateText, offsetText)
                    val patch = MetadataEditPatch(
                        title = if (!isBulk || title.isNotBlank()) title else null,
                        description = if (!isBulk || description.isNotBlank()) description else null,
                        author = if (!isBulk || author.isNotBlank()) author else null,
                        copyright = if (!isBulk || copyright.isNotBlank()) copyright else null,
                        rating = rating,
                        clearRating = !isBulk && rating == null && meta?.rating != null,
                        label = if (!isBulk || label.isNotBlank()) label else null,
                        keywordsAdd = if (isBulk) kwList else emptyList(),
                        keywordsReplace = if (!isBulk) kwList else null,
                        setCaptureDateMillis = parsedDate,
                        setTimezoneOffset = offsetText.trim().takeIf { it.isNotEmpty() },
                        setLatitude = latText.trim().toDoubleOrNull(),
                        setLongitude = lonText.trim().toDoubleOrNull(),
                        setAltitudeMeters = altText.trim().toDoubleOrNull(),
                        city = if (!isBulk || city.isNotBlank()) city else null,
                        state = if (!isBulk || state.isNotBlank()) state else null,
                        country = if (!isBulk || country.isNotBlank()) country else null,
                        writeMode = writeMode
                    )
                    onApplyPatch(patch)
                },
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isSaving) "Saving…" else if (isBulk) "Apply to ${selectedItems.size} Items" else "Save Changes")
            }
        }
    }
}

@Composable
private fun CameraAndExposureEditorCard(
    isBulk: Boolean,
    meta: UnifiedMediaMetadata?,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    isSaving: Boolean,
    onApplyPatch: (MetadataEditPatch) -> Unit
) {
    var make by remember(meta) { mutableStateOf(if (!isBulk) meta?.make.orEmpty() else "") }
    var model by remember(meta) { mutableStateOf(if (!isBulk) meta?.model.orEmpty() else "") }
    var lensModel by remember(meta) { mutableStateOf(if (!isBulk) meta?.lens.orEmpty() else "") }
    var software by remember(meta) { mutableStateOf(if (!isBulk) meta?.software.orEmpty() else "") }
    var userComment by remember(meta) { mutableStateOf("") }
    var cameraOwner by remember(meta) { mutableStateOf("") }
    var isoText by remember(meta) { mutableStateOf(if (!isBulk) meta?.iso?.toString().orEmpty() else "") }
    var apertureText by remember(meta) { mutableStateOf(if (!isBulk) meta?.aperture?.let { String.format(Locale.US, "%.2f", it) }.orEmpty() else "") }
    var shutterText by remember(meta) { mutableStateOf(if (!isBulk) meta?.shutterSeconds?.let { String.format(Locale.US, "%.5f", it) }.orEmpty() else "") }
    var focalText by remember(meta) { mutableStateOf(if (!isBulk) meta?.focalLengthMm?.let { String.format(Locale.US, "%.1f", it) }.orEmpty() else "") }
    var focal35Text by remember(meta) { mutableStateOf(if (!isBulk) meta?.focalLength35mm?.toString().orEmpty() else "") }
    var evText by remember(meta) { mutableStateOf(if (!isBulk) meta?.exposureBiasEv?.let { String.format(Locale.US, "%.2f", it) }.orEmpty() else "") }
    var orientation by remember(meta) { mutableStateOf(if (!isBulk) meta?.orientation else null) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Camera, Lens & Exposure EXIF",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTextField(value = make, onValueChange = { make = it }, label = { Text("Make") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = model, onValueChange = { model = it }, label = { Text("Model") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            MetadataTextField(value = lensModel, onValueChange = { lensModel = it }, label = { Text("LensModel") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTextField(value = software, onValueChange = { software = it }, label = { Text("Software") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = cameraOwner, onValueChange = { cameraOwner = it }, label = { Text("Owner") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            MetadataTextField(value = userComment, onValueChange = { userComment = it }, label = { Text("UserComment") }, singleLine = true, modifier = Modifier.fillMaxWidth())

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTextField(value = isoText, onValueChange = { isoText = it }, label = { Text("ISO") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = apertureText, onValueChange = { apertureText = it }, label = { Text("f/Stop") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = shutterText, onValueChange = { shutterText = it }, label = { Text("Shutter (s)") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetadataTextField(value = focalText, onValueChange = { focalText = it }, label = { Text("Focal (mm)") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = focal35Text, onValueChange = { focal35Text = it }, label = { Text("35mm Eq") }, singleLine = true, modifier = Modifier.weight(1f))
                MetadataTextField(value = evText, onValueChange = { evText = it }, label = { Text("Bias (EV)") }, singleLine = true, modifier = Modifier.weight(1f))
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("EXIF Orientation", style = MaterialTheme.typography.labelLarge)
                CenteredScrollablePillRow(spacing = 6.dp) {
                    listOf(
                        1 to "1 · Normal",
                        3 to "3 · 180°",
                        6 to "6 · 90° CW",
                        8 to "8 · 270° CW",
                        2 to "2 · Flip H",
                        4 to "4 · Flip V"
                    ).forEach { (code, lbl) ->
                        MetadataChoicePill(lbl, orientation == code, { orientation = if (orientation == code) null else code })
                    }
                }
            }

            Button(
                onClick = {
                    val patch = MetadataEditPatch(
                        make = make.trim().takeIf { it.isNotEmpty() },
                        model = model.trim().takeIf { it.isNotEmpty() },
                        lensModel = lensModel.trim().takeIf { it.isNotEmpty() },
                        software = software.trim().takeIf { it.isNotEmpty() },
                        userComment = userComment.trim().takeIf { it.isNotEmpty() },
                        cameraOwner = cameraOwner.trim().takeIf { it.isNotEmpty() },
                        orientation = orientation,
                        iso = isoText.trim().toIntOrNull(),
                        aperture = apertureText.trim().toDoubleOrNull(),
                        shutterSeconds = shutterText.trim().toDoubleOrNull(),
                        focalLengthMm = focalText.trim().toDoubleOrNull(),
                        focalLength35mm = focal35Text.trim().toIntOrNull(),
                        exposureBiasEv = evText.trim().toDoubleOrNull(),
                        writeMode = writeMode
                    )
                    onApplyPatch(patch)
                },
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isSaving) "Saving…" else "Write Camera & Exposure EXIF")
            }
        }
    }
}

@Composable
private fun RawTagInspectorCard(
    item: MediaItem?,
    meta: UnifiedMediaMetadata?,
    isLoading: Boolean,
    cardBorder: BorderStroke,
    onAddTagClick: () -> Unit,
    onEditTagClick: (MetadataTagEntry) -> Unit
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var selectedNs by remember { mutableStateOf<MetadataNamespace?>(null) }
    var showRawKeys by remember { mutableStateOf(true) }

    val allTags = meta?.allTags.orEmpty()
    val namespaces = remember(allTags) { allTags.map { it.namespace }.distinct() }
    val filtered = remember(allTags, search, selectedNs) {
        val q = search.trim().lowercase(Locale.ROOT)
        allTags.filter { entry ->
            val nsOk = selectedNs == null || entry.namespace == selectedNs
            val qOk = q.isEmpty() ||
                entry.key.lowercase(Locale.ROOT).contains(q) ||
                entry.displayName.lowercase(Locale.ROOT).contains(q) ||
                entry.rawValue.lowercase(Locale.ROOT).contains(q) ||
                entry.formattedValue.lowercase(Locale.ROOT).contains(q)
            nsOk && qOk
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Raw Tag Inspector (${filtered.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MetadataChoicePill("-s Raw", showRawKeys, { showRawKeys = !showRawKeys })
                    FilledTonalButton(
                        onClick = onAddTagClick,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Tag")
                    }
                }
            }

            MetadataTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Filter EXIF, XMP, IPTC, GPS, MakerNotes…") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (namespaces.isNotEmpty()) {
                CenteredScrollablePillRow(spacing = 6.dp) {
                    MetadataChoicePill("All (${allTags.size})", selectedNs == null, { selectedNs = null })
                    namespaces.forEach { ns ->
                        val count = allTags.count { it.namespace == ns }
                        MetadataChoicePill(
                            label = "${ns.displayName} ($count)",
                            selected = selectedNs == ns,
                            onClick = { selectedNs = if (selectedNs == ns) null else ns }
                        )
                    }
                }
            }

            if (isLoading && meta == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
            } else if (filtered.isEmpty()) {
                Text(
                    text = if (item == null) "Select a file to inspect tags." else "No tags match your filter.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                filtered.forEach { entry ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText(entry.key, entry.rawValue))
                                Toast.makeText(context, "Copied ${entry.key}", Toast.LENGTH_SHORT).show()
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(0.46f)) {
                                Text(
                                    text = if (showRawKeys) "${entry.namespace.name}:${entry.key}" else entry.displayName,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = if (showRawKeys) FontFamily.Monospace else FontFamily.Default,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (showRawKeys) entry.rawValue else entry.formattedValue,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = if (showRawKeys) FontFamily.Monospace else FontFamily.Default,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(0.44f)
                            )
                            IconButton(
                                onClick = { onEditTagClick(entry) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Edit,
                                    contentDescription = "Edit ${entry.key}",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                if (filtered.size > 200) {
                    Text(
                        text = "Showing first 200 of ${filtered.size} tags. Use search to narrow down.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MetadataAuditMetricRow(
    label: String,
    value: String,
    highlightError: Boolean = false,
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (highlightError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            )
        }
    }
}


@Composable
private fun MetadataBottomNavigationBar(
    activeTab: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Triple(0, "Edit", Icons.Outlined.Edit),
        Triple(1, "CLI", Icons.Default.DesktopWindows),
        Triple(2, "History", Icons.Default.History),
        Triple(3, "Settings", Icons.Outlined.Settings)
    )
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .testTag("metadata_bottom_navigation_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { (index, label, icon) ->
                val selected = activeTab == index
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (isPressed) 0.94f else 1.0f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh),
                    label = "metadata_nav_item_press"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, radius = 32.dp),
                            onClick = { onSelectTab(index) }
                        )
                        .padding(vertical = 4.dp)
                        .testTag("metadata_nav_${label.lowercase(Locale.ROOT)}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                Color.Transparent
                            },
                            modifier = Modifier
                                .height(30.dp)
                                .width(if (selected) 52.dp else 36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    tint = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MetadataTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = textStyle,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        shape = RoundedCornerShape(22.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)
        )
    )
}
