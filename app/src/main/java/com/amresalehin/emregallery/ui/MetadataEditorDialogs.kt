package com.amresalehin.emregallery.ui

import android.location.Geocoder
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.metadata.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Unified single-item and bulk metadata editor dialog supporting:
 * - Details (Title, Description, Author, Copyright, Rating 0-5, Color Label, Keywords, Presets)
 * - Date & Time (Exact ISO/YYYY-MM-DD HH:mm:ss, Shift ±days/hours/minutes, Timezone offset)
 * - GPS & Location (OSMDroid interactive map pin-drop, place search, manual lat/lon/alt, Strip GPS)
 * - Write Mode (Auto, Embedded, XMP Sidecar, Both) + C2PA Tamper Warning guard
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MetadataEditorBottomSheet(
    items: List<MediaItem>,
    initialMetadata: UnifiedMediaMetadata? = null,
    onDismiss: () -> Unit,
    onApplied: (batchId: String, summary: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isBulk = items.size > 1

    var activeSection by remember { mutableIntStateOf(0) } // 0 = Details, 1 = Date/Time, 2 = GPS
    var title by remember { mutableStateOf(if (!isBulk) initialMetadata?.title.orEmpty() else "") }
    var description by remember { mutableStateOf(if (!isBulk) initialMetadata?.description.orEmpty() else "") }
    var author by remember { mutableStateOf(if (!isBulk) initialMetadata?.author.orEmpty() else "") }
    var copyright by remember { mutableStateOf(if (!isBulk) initialMetadata?.copyright.orEmpty() else "") }
    var keywordsText by remember { mutableStateOf(if (!isBulk) initialMetadata?.keywords?.joinToString(", ").orEmpty() else "") }
    var rating by remember { mutableStateOf(if (!isBulk) initialMetadata?.rating else null) }
    var label by remember { mutableStateOf(if (!isBulk) initialMetadata?.label.orEmpty() else "") }

    // Date/Time state
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }
    var exactDateText by remember {
        mutableStateOf(
            if (!isBulk && initialMetadata?.captureDateMillis != null) {
                dateFmt.format(Date(initialMetadata.captureDateMillis))
            } else {
                ""
            }
        )
    }
    var shiftDays by remember { mutableStateOf("0") }
    var shiftHours by remember { mutableStateOf("0") }
    var shiftMinutes by remember { mutableStateOf("0") }
    var timezoneOffset by remember { mutableStateOf(if (!isBulk) initialMetadata?.offsetTimeOriginal.orEmpty() else "") }

    // GPS state
    var latText by remember { mutableStateOf(if (!isBulk) initialMetadata?.latitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty() else "") }
    var lonText by remember { mutableStateOf(if (!isBulk) initialMetadata?.longitude?.let { String.format(Locale.US, "%.6f", it) }.orEmpty() else "") }
    var altText by remember { mutableStateOf(if (!isBulk) initialMetadata?.altitudeMeters?.let { String.format(Locale.US, "%.1f", it) }.orEmpty() else "") }
    var placeSearch by remember { mutableStateOf("") }
    var clearGps by remember { mutableStateOf(false) }

    var writeMode by remember { mutableStateOf(SidecarSyncManager.getDefaultWriteMode(context)) }
    var isSaving by remember { mutableStateOf(false) }
    var pendingC2paPatch by remember { mutableStateOf<MetadataEditPatch?>(null) }
    val presets = remember { MetadataPresetStore.loadPresets(context) }

    fun buildPatch(allowC2pa: Boolean = false): MetadataEditPatch {
        val parsedDate = exactDateText.trim().takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { dateFmt.parse(raw)?.time }.getOrNull()
        }
        val d = shiftDays.trim().toLongOrNull() ?: 0L
        val h = shiftHours.trim().toLongOrNull() ?: 0L
        val m = shiftMinutes.trim().toLongOrNull() ?: 0L
        val shiftMs = ((d * 24L + h) * 60L + m) * 60_000L

        val parsedLat = latText.trim().toDoubleOrNull()
        val parsedLon = lonText.trim().toDoubleOrNull()
        val parsedAlt = altText.trim().toDoubleOrNull()

        val kwList = keywordsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }

        return MetadataEditPatch(
            title = if (!isBulk || title.isNotBlank()) title.takeIf { !isBulk || it.isNotBlank() } else null,
            description = if (!isBulk || description.isNotBlank()) description.takeIf { !isBulk || it.isNotBlank() } else null,
            author = if (!isBulk || author.isNotBlank()) author.takeIf { !isBulk || it.isNotBlank() } else null,
            copyright = if (!isBulk || copyright.isNotBlank()) copyright.takeIf { !isBulk || it.isNotBlank() } else null,
            rating = rating,
            label = if (!isBulk || label.isNotBlank()) label.takeIf { !isBulk || it.isNotBlank() } else null,
            keywordsAdd = if (isBulk) kwList else emptyList(),
            keywordsReplace = if (!isBulk) kwList else null,
            setCaptureDateMillis = if (shiftMs == 0L) parsedDate else null,
            shiftCaptureDateMillis = shiftMs.takeIf { it != 0L },
            setTimezoneOffset = timezoneOffset.trim().takeIf { it.isNotEmpty() },
            setLatitude = if (!clearGps) parsedLat else null,
            setLongitude = if (!clearGps) parsedLon else null,
            setAltitudeMeters = if (!clearGps) parsedAlt else null,
            clearGps = clearGps,
            writeMode = writeMode,
            allowC2paOverride = allowC2pa
        )
    }

    fun executeSave(patch: MetadataEditPatch) {
        if (isSaving) return
        isSaving = true
        scope.launch {
            if (isBulk) {
                val res = BulkMetadataEditor.applyBulkPatch(context, items, patch)
                isSaving = false
                if (res.c2paSkipped > 0 && !patch.allowC2paOverride) {
                    Toast.makeText(
                        context,
                        "Updated ${res.succeeded}/${res.totalItems} (${res.c2paSkipped} C2PA-signed skipped)",
                        Toast.LENGTH_LONG
                    ).show()
                }
                onApplied(res.batchId, res.summary)
                onDismiss()
            } else {
                val batchId = MetadataUndoStore.getInstance(context).newBatchId()
                val summary = MetadataWriteEngine.summarizePatch(patch)
                val outcome = withContext(Dispatchers.IO) {
                    MetadataWriteEngine.applyEdit(context, items.first(), patch, batchId, summary)
                }
                isSaving = false
                when (outcome) {
                    is MetadataWriteOutcome.Success -> {
                        onApplied(batchId, summary)
                        onDismiss()
                    }
                    is MetadataWriteOutcome.NeedsC2paConfirmation -> {
                        pendingC2paPatch = patch
                    }
                    is MetadataWriteOutcome.NeedsScopedStoragePermission -> {
                        Toast.makeText(
                            context,
                            "Grant All Files Access in Settings to edit embedded metadata directly",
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (isBulk) "Bulk Edit Metadata (${items.size})" else "Edit Metadata",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (!isBulk) {
                        Text(
                            text = items.first().name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Button(
                    onClick = { executeSave(buildPatch()) },
                    enabled = !isSaving
                ) {
                    Text(if (isSaving) "Saving..." else "Apply")
                }
            }

            Spacer(Modifier.height(10.dp))

            // Section selector pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = activeSection == 0,
                    onClick = { activeSection = 0 },
                    label = { Text("Details") },
                    leadingIcon = { Icon(Icons.Default.Description, null, Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = activeSection == 1,
                    onClick = { activeSection = 1 },
                    label = { Text("Date & Time") },
                    leadingIcon = { Icon(Icons.Default.Schedule, null, Modifier.size(16.dp)) }
                )
                FilterChip(
                    selected = activeSection == 2,
                    onClick = { activeSection = 2 },
                    label = { Text("GPS") },
                    leadingIcon = { Icon(Icons.Default.AddLocationAlt, null, Modifier.size(16.dp)) }
                )
            }

            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (activeSection) {
                    0 -> {
                        if (presets.isNotEmpty()) {
                            Text("Apply Preset", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                presets.forEach { preset ->
                                    AssistChip(
                                        onClick = {
                                            if (preset.author.isNotBlank()) author = preset.author
                                            if (preset.copyright.isNotBlank()) copyright = preset.copyright
                                            if (preset.label.isNotBlank()) label = preset.label
                                            if (preset.rating != null) rating = preset.rating
                                            if (preset.keywords.isNotEmpty()) {
                                                keywordsText = preset.keywords.joinToString(", ")
                                            }
                                        },
                                        label = { Text(preset.name) }
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            label = { Text(if (isBulk) "Title (leave blank to keep)" else "Title") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            label = { Text("Description / Caption") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = author,
                            onValueChange = { author = it },
                            label = { Text("Author / Creator") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = copyright,
                            onValueChange = { copyright = it },
                            label = { Text("Copyright") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = keywordsText,
                            onValueChange = { keywordsText = it },
                            label = { Text(if (isBulk) "Add Keywords (comma-separated)" else "Keywords (comma-separated)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Star Rating
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("Rating:", style = MaterialTheme.typography.labelLarge)
                            (1..5).forEach { star ->
                                IconButton(
                                    onClick = { rating = if (rating == star) null else star },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Star,
                                        contentDescription = "$star stars",
                                        tint = if ((rating ?: 0) >= star) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant
                                    )
                                }
                            }
                        }

                        // Color Label
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("", "Red", "Yellow", "Green", "Blue", "Purple").forEach { lbl ->
                                FilterChip(
                                    selected = label.equals(lbl, ignoreCase = true),
                                    onClick = { label = lbl },
                                    label = { Text(lbl.ifBlank { "No label" }) }
                                )
                            }
                        }
                    }

                    1 -> {
                        Text(
                            text = "Set Exact Date & Time (yyyy-MM-dd HH:mm:ss)",
                            style = MaterialTheme.typography.labelLarge
                        )
                        OutlinedTextField(
                            value = exactDateText,
                            onValueChange = { exactDateText = it },
                            placeholder = { Text("2026-12-13 18:30:00") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Or Shift Timestamps by Offset (for wrong camera clocks)",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = shiftDays,
                                onValueChange = { shiftDays = it },
                                label = { Text("Days") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = shiftHours,
                                onValueChange = { shiftHours = it },
                                label = { Text("Hours") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = shiftMinutes,
                                onValueChange = { shiftMinutes = it },
                                label = { Text("Minutes") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        OutlinedTextField(
                            value = timezoneOffset,
                            onValueChange = { timezoneOffset = it },
                            label = { Text("Timezone Offset (e.g. +05:30, -08:00)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    2 -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Strip GPS Coordinates", style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = clearGps, onCheckedChange = { clearGps = it })
                        }

                        if (!clearGps) {
                            // Place search
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = placeSearch,
                                    onValueChange = { placeSearch = it },
                                    label = { Text("Search city or address") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalButton(
                                    onClick = {
                                        val q = placeSearch.trim()
                                        if (q.isEmpty()) return@FilledTonalButton
                                        scope.launch {
                                            val resolved = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    @Suppress("DEPRECATION")
                                                    Geocoder(context, Locale.getDefault()).getFromLocationName(q, 1)?.firstOrNull()
                                                }.getOrNull()
                                            }
                                            if (resolved != null) {
                                                latText = String.format(Locale.US, "%.6f", resolved.latitude)
                                                lonText = String.format(Locale.US, "%.6f", resolved.longitude)
                                            } else {
                                                Toast.makeText(context, "Place not found", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                ) {
                                    Text("Find")
                                }
                            }

                            // Interactive OSMDroid pin-drop map
                            val initialLat = latText.toDoubleOrNull() ?: 22.5726
                            val initialLon = lonText.toDoubleOrNull() ?: 88.3639
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(210.dp)
                            ) {
                                AndroidView(
                                    factory = { ctx ->
                                        MapView(ctx).apply {
                                            setTileSource(TileSourceFactory.MAPNIK)
                                            setMultiTouchControls(true)
                                            controller.setZoom(12.0)
                                            val startPt = GeoPoint(initialLat, initialLon)
                                            controller.setCenter(startPt)
                                            val marker = Marker(this).apply {
                                                position = startPt
                                                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                                                title = "Selected location"
                                            }
                                            overlays.add(marker)
                                            overlays.add(
                                                MapEventsOverlay(object : MapEventsReceiver {
                                                    override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                                                        marker.position = p
                                                        latText = String.format(Locale.US, "%.6f", p.latitude)
                                                        lonText = String.format(Locale.US, "%.6f", p.longitude)
                                                        invalidate()
                                                        return true
                                                    }

                                                    override fun longPressHelper(p: GeoPoint): Boolean = false
                                                })
                                            )
                                        }
                                    },
                                    update = { mapView ->
                                        val la = latText.toDoubleOrNull()
                                        val lo = lonText.toDoubleOrNull()
                                        if (la != null && lo != null) {
                                            val pt = GeoPoint(la, lo)
                                            mapView.overlays.filterIsInstance<Marker>().firstOrNull()?.position = pt
                                            mapView.controller.animateTo(pt)
                                            mapView.invalidate()
                                        }
                                    }
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = latText,
                                    onValueChange = { latText = it },
                                    label = { Text("Latitude") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = lonText,
                                    onValueChange = { lonText = it },
                                    label = { Text("Longitude") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = altText,
                                    onValueChange = { altText = it },
                                    label = { Text("Alt (m)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.8f)
                                )
                            }
                        }
                    }
                }

                // Write mode selector
                Spacer(Modifier.height(4.dp))
                Text("Write Strategy", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MetadataWriteMode.entries.forEach { mode ->
                        FilterChip(
                            selected = writeMode == mode,
                            onClick = { writeMode = mode },
                            label = {
                                Text(
                                    when (mode) {
                                        MetadataWriteMode.AUTO -> "Smart"
                                        MetadataWriteMode.EMBEDDED_ONLY -> "Embedded"
                                        MetadataWriteMode.SIDECAR_ONLY -> ".xmp Sidecar"
                                        MetadataWriteMode.BOTH -> "Both"
                                    }
                                )
                            }
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // C2PA cryptographic signature warning dialog
    pendingC2paPatch?.let { patch ->
        AlertDialog(
            onDismissRequest = { pendingC2paPatch = null },
            icon = { Icon(Icons.Default.Shield, contentDescription = null) },
            title = { Text("C2PA Content Credentials Detected") },
            text = {
                Text(
                    "Modifying embedded EXIF/XMP inside this file will invalidate its cryptographic C2PA signature. " +
                        "Save to a companion .xmp sidecar instead to preserve authenticity?"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingC2paPatch = null
                        executeSave(patch.copy(writeMode = MetadataWriteMode.SIDECAR_ONLY))
                    }
                ) {
                    Text("Save to .xmp Sidecar")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingC2paPatch = null
                        executeSave(patch.copy(allowC2paOverride = true))
                    }
                ) {
                    Text("Overwrite Anyway")
                }
            }
        )
    }
}

/**
 * Dialog displaying recent metadata edit batches from [MetadataUndoStore] with one-tap Revert.
 */
@Composable
fun MetadataUndoHistoryDialog(
    allMediaByUri: Map<String, MediaItem>,
    onDismiss: () -> Unit,
    onReverted: (Int) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var batches by remember { mutableStateOf<List<MetadataUndoBatchSummary>>(emptyList()) }
    var busyBatchId by remember { mutableStateOf<String?>(null) }
    val fmt = remember { SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH) }

    LaunchedEffect(Unit) {
        batches = withContext(Dispatchers.IO) {
            MetadataUndoStore.getInstance(context).listRecentBatches()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Metadata Edit History") },
        text = {
            if (batches.isEmpty()) {
                Text(
                    text = "No recent metadata edits recorded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    batches.forEach { batch ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = batch.summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "${batch.itemCount} item(s) · ${fmt.format(Date(batch.createdAtMillis))}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(
                                    enabled = busyBatchId == null,
                                    onClick = {
                                        busyBatchId = batch.batchId
                                        scope.launch {
                                            val count = withContext(Dispatchers.IO) {
                                                MetadataWriteEngine.revertBatch(context, batch.batchId, allMediaByUri)
                                            }
                                            batches = withContext(Dispatchers.IO) {
                                                MetadataUndoStore.getInstance(context).listRecentBatches()
                                            }
                                            busyBatchId = null
                                            onReverted(count)
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Revert")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}


/**
 * Settings & Library Metadata Audit dialog launched from SettingsScreen.
 */
@Composable
fun MetadataSettingsDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var writeMode by remember { mutableStateOf(SidecarSyncManager.getDefaultWriteMode(context)) }
    var autoSidecar by remember { mutableStateOf(SidecarSyncManager.isAutoSidecarEnabled(context)) }
    var namingStyle by remember { mutableStateOf(SidecarSyncManager.getSidecarNamingStyle(context)) }
    var scrubOnShare by remember { mutableStateOf(SidecarSyncManager.isScrubOnShareDefault(context)) }
    var audit by remember { mutableStateOf<UnifiedMetadataStore.MetadataAuditSummary?>(null) }

    LaunchedEffect(Unit) {
        audit = withContext(Dispatchers.IO) {
            UnifiedMetadataStore.getInstance(context).computeAuditSummary()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Metadata & Sidecars") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Default Write Strategy", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MetadataWriteMode.entries.forEach { mode ->
                        FilterChip(
                            selected = writeMode == mode,
                            onClick = {
                                writeMode = mode
                                SidecarSyncManager.setDefaultWriteMode(context, mode)
                            },
                            label = {
                                Text(
                                    when (mode) {
                                        MetadataWriteMode.AUTO -> "Smart"
                                        MetadataWriteMode.EMBEDDED_ONLY -> "Embedded"
                                        MetadataWriteMode.SIDECAR_ONLY -> ".xmp"
                                        MetadataWriteMode.BOTH -> "Both"
                                    }
                                )
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-write .xmp sidecars", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Keep portable XMP sidecars synced on every edit",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = autoSidecar,
                        onCheckedChange = {
                            autoSidecar = it
                            SidecarSyncManager.setAutoSidecarEnabled(context, it)
                        }
                    )
                }

                Text("Sidecar Naming Convention", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SidecarSyncManager.SidecarNamingStyle.entries.forEach { style ->
                        FilterChip(
                            selected = namingStyle == style,
                            onClick = {
                                namingStyle = style
                                SidecarSyncManager.setSidecarNamingStyle(context, style)
                            },
                            label = {
                                Text(
                                    if (style == SidecarSyncManager.SidecarNamingStyle.BASE_XMP) "IMG.xmp"
                                    else "IMG.jpg.xmp"
                                )
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Privacy-scrub on Share", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Strip GPS, camera serial & software by default when sharing",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = scrubOnShare,
                        onCheckedChange = {
                            scrubOnShare = it
                            SidecarSyncManager.setScrubOnShareDefault(context, it)
                        }
                    )
                }

                audit?.let { a ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Library Metadata Audit",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text("Indexed items: ${a.totalScanned}", style = MaterialTheme.typography.bodySmall)
                            Text("With GPS: ${a.withGpsCount} · HDR Videos: ${a.hdrVideoCount}", style = MaterialTheme.typography.bodySmall)
                            Text("C2PA Credentials: ${a.withC2paCount} · .xmp Sidecars: ${a.withSidecarCount}", style = MaterialTheme.typography.bodySmall)
                            Text("Takeout JSON: ${a.withTakeoutCount} · Conflicts: ${a.conflictCount}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}
