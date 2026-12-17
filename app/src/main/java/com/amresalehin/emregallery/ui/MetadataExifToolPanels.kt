package com.amresalehin.emregallery.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.metadata.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun MetadataChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
internal fun ExifToolWorkbenchSection(
    allMedia: List<MediaItem>,
    selectedItems: List<MediaItem>,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    onOperationCompleted: (summary: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeTool by remember { mutableIntStateOf(0) }
    var busyLabel by remember { mutableStateOf<String?>(null) }
    var progressPair by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val toolTabs = remember {
        listOf("Command", "Dates", "Clone", "Strip", "GPX", "Export & .xmp", "Presets")
    }

    fun runBusy(label: String, block: suspend () -> String) {
        if (busyLabel != null) return
        busyLabel = label
        progressPair = null
        scope.launch {
            val message = try {
                block()
            } finally {
                busyLabel = null
                progressPair = null
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            onOperationCompleted(message)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            toolTabs.forEachIndexed { index, title ->
                MetadataChoicePill(
                    label = title,
                    selected = activeTool == index,
                    onClick = { activeTool = index }
                )
            }
        }

        if (busyLabel != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = cardBorder
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = progressPair?.let { (done, total) -> "$busyLabel ($done/$total)" } ?: busyLabel.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        var lastCliOutput by remember { mutableStateOf<String?>(null) }

        when (activeTool) {
            0 -> ExifToolCommandRunnerCard(
                selectedItems = selectedItems,
                writeMode = writeMode,
                cardBorder = cardBorder,
                isBusy = busyLabel != null,
                lastOutput = lastCliOutput,
                onExecute = { rawCmd ->
                    runBusy("Running ExifTool") {
                        val out = ExifToolEngine.executeCliCommand(context, selectedItems, rawCmd, writeMode) { done, total ->
                            progressPair = done to total
                        }
                        lastCliOutput = listOfNotNull(
                            out.stdout.takeIf { it.isNotBlank() },
                            out.stderr.takeIf { it.isNotBlank() }?.let { "STDERR:\n$it" }
                        ).joinToString("\n").takeIf { it.isNotBlank() }
                        formatBulkOutcome(out.bulkResult)
                    }
                }
            )

            1 -> ExifToolDateBatchCard(
                selectedItems = selectedItems,
                writeMode = writeMode,
                cardBorder = cardBorder,
                isBusy = busyLabel != null,
                onApplyIncremental = { startMs, stepSec, tz, sortOrder ->
                    runBusy("Applying incremental timestamps") {
                        val res = ExifToolEngine.applyIncrementalTimestamps(
                            context, selectedItems, startMs, stepSec, tz, sortOrder, writeMode
                        ) { done, total -> progressPair = done to total }
                        formatBulkOutcome(res)
                    }
                },
                onApplyFilenameDates = {
                    val plan = ExifToolEngine.parseCommand("-DateTimeOriginal<Filename", writeMode)
                    runBusy("Parsing dates from filenames") {
                        val res = ExifToolEngine.executeCommandPlan(context, selectedItems, plan) { done, total ->
                            progressPair = done to total
                        }
                        formatBulkOutcome(res)
                    }
                },
                onSyncFileMtimeToExif = {
                    val patch = MetadataEditPatch(syncFileMtimeToExif = true, writeMode = writeMode)
                    runBusy("Syncing file timestamps") {
                        val res = BulkMetadataEditor.applyBulkPatch(context, selectedItems, patch) { done, total ->
                            progressPair = done to total
                        }
                        formatBulkOutcome(res)
                    }
                },
                onSyncExifFromFileMtime = {
                    val patch = MetadataEditPatch(syncExifFromFileMtime = true, writeMode = writeMode)
                    runBusy("Writing EXIF from file times") {
                        val res = BulkMetadataEditor.applyBulkPatch(context, selectedItems, patch) { done, total ->
                            progressPair = done to total
                        }
                        formatBulkOutcome(res)
                    }
                }
            )

            2 -> ExifToolCloneCard(
                allMedia = allMedia,
                selectedItems = selectedItems,
                writeMode = writeMode,
                cardBorder = cardBorder,
                isBusy = busyLabel != null,
                onClone = { source, cam, date, gps, ed, kw, sw ->
                    runBusy("Cloning tags from ${source.name}") {
                        val patch = withContext(Dispatchers.IO) {
                            ExifToolEngine.buildCloneMetadataPatch(
                                context = context,
                                sourceItem = source,
                                copyCameraAndExposure = cam,
                                copyDateAndTime = date,
                                copyGpsAndLocation = gps,
                                copyEditorial = ed,
                                copyKeywordsAndRating = kw,
                                copySoftwareAndOrientation = sw,
                                writeMode = writeMode
                            )
                        }
                        if (!patch.hasAnyChange) {
                            "No matching metadata found on ${source.name}"
                        } else {
                            val res = BulkMetadataEditor.applyBulkPatch(context, selectedItems, patch) { done, total ->
                                progressPair = done to total
                            }
                            formatBulkOutcome(res)
                        }
                    }
                }
            )

            3 -> ExifToolStripScrubCard(
                selectedItems = selectedItems,
                writeMode = writeMode,
                cardBorder = cardBorder,
                isBusy = busyLabel != null,
                onApplyInPlace = { patch ->
                    runBusy("Stripping metadata") {
                        val res = BulkMetadataEditor.applyBulkPatch(context, selectedItems, patch) { done, total ->
                            progressPair = done to total
                        }
                        formatBulkOutcome(res)
                    }
                },
                onShareScrubbed = { options ->
                    runBusy("Creating privacy-scrubbed copies") {
                        val uris = withContext(Dispatchers.IO) {
                            selectedItems.mapNotNull { item ->
                                MetadataPrivacyScrubber.createScrubbedShareUri(context, item, options)
                            }
                        }
                        if (uris.isEmpty()) {
                            "No supported images to scrub (JPEG/PNG/WebP)"
                        } else {
                            val intent = if (uris.size == 1) {
                                Intent(Intent.ACTION_SEND).apply {
                                    type = "image/*"
                                    putExtra(Intent.EXTRA_STREAM, uris.first())
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                            } else {
                                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                    type = "image/*"
                                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(intent, "Share scrubbed media"))
                            }
                            "Prepared ${uris.size} scrubbed copy(ies) for share"
                        }
                    }
                }
            )

            4 -> ExifToolGpxGeotagCard(
                selectedItems = selectedItems,
                writeMode = writeMode,
                cardBorder = cardBorder,
                isBusy = busyLabel != null,
                onApplyGpx = { track, maxGapSec, offsetSec ->
                    runBusy("Geotagging from GPX track") {
                        val res = ExifToolEngine.applyGpxGeotag(
                            context, selectedItems, track, maxGapSec, offsetSec, writeMode
                        ) { done, total -> progressPair = done to total }
                        formatBulkOutcome(res)
                    }
                }
            )

            5 -> ExifToolSidecarAndExportCard(
                selectedItems = selectedItems,
                writeMode = writeMode,
                cardBorder = cardBorder,
                isBusy = busyLabel != null,
                onExportJson = { grouped ->
                    runBusy("Exporting ExifTool JSON") {
                        val res = ExifToolEngine.exportSelectedMetadata(context, selectedItems, asCsv = false, includeGroupNames = grouped)
                        res.fold(
                            onSuccess = { exported ->
                                shareExportedFile(context, exported.shareUri, "application/json", "Share ExifTool JSON")
                                "Saved ${exported.file.name}"
                            },
                            onFailure = { "Export failed: ${it.message}" }
                        )
                    }
                },
                onExportCsv = {
                    runBusy("Exporting ExifTool CSV") {
                        val res = ExifToolEngine.exportSelectedMetadata(context, selectedItems, asCsv = true)
                        res.fold(
                            onSuccess = { exported ->
                                shareExportedFile(context, exported.shareUri, "text/csv", "Share ExifTool CSV")
                                "Saved ${exported.file.name}"
                            },
                            onFailure = { "Export failed: ${it.message}" }
                        )
                    }
                },
                onBatchExportXmp = { ai, notes, faces ->
                    runBusy("Exporting .xmp sidecars") {
                        val (ok, fail) = ExifToolEngine.batchExportSidecars(
                            context, selectedItems, ai, notes, faces
                        ) { done, total -> progressPair = done to total }
                        "Exported $ok/${selectedItems.size} .xmp sidecars" + if (fail > 0) " ($fail failed)" else ""
                    }
                },
                onBatchImportXmp = {
                    runBusy("Importing .xmp to EXIF") {
                        val res = ExifToolEngine.batchImportSidecarsToEmbedded(context, selectedItems) { done, total ->
                            progressPair = done to total
                        }
                        formatBulkOutcome(res)
                    }
                },
                onBatchBakeTakeout = {
                    runBusy("Baking Takeout JSON") {
                        val res = BulkMetadataEditor.bakeTakeoutSidecars(context, selectedItems, writeMode) { done, total ->
                            progressPair = done to total
                        }
                        formatBulkOutcome(res)
                    }
                }
            )

            6 -> ExifToolPresetsManagerCard(
                selectedItems = selectedItems,
                writeMode = writeMode,
                cardBorder = cardBorder,
                isBusy = busyLabel != null,
                onApplyPreset = { preset ->
                    runBusy("Applying preset ${preset.name}") {
                        val res = BulkMetadataEditor.applyBulkPatch(
                            context, selectedItems, preset.toEditPatch(writeMode)
                        ) { done, total -> progressPair = done to total }
                        formatBulkOutcome(res)
                    }
                }
            )
        }
    }
}

private fun formatBulkOutcome(res: BulkMetadataEditor.BulkEditResult): String {
    val parts = ArrayList<String>()
    parts.add("Updated ${res.succeeded}/${res.totalItems}")
    if (res.c2paSkipped > 0) parts.add("${res.c2paSkipped} C2PA skipped")
    if (res.needsPermissionUris.isNotEmpty()) parts.add("${res.needsPermissionUris.size} need All Files Access")
    if (res.failed > 0) parts.add("${res.failed} failed")
    return parts.joinToString(" · ")
}

private fun shareExportedFile(context: android.content.Context, uri: Uri?, mime: String, title: String) {
    if (uri == null) return
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }
}

@Composable
private fun ExifToolCommandRunnerCard(
    selectedItems: List<MediaItem>,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    isBusy: Boolean,
    lastOutput: String?,
    onExecute: (String) -> Unit
) {
    val context = LocalContext.current
    val isRealPerl = remember { RealExifToolBridge.isAvailable(context) }
    var exiftoolVersion by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(isRealPerl) {
        if (isRealPerl) {
            exiftoolVersion = RealExifToolBridge.getVersion(context)
        }
    }

    var commandText by remember { mutableStateOf("") }
    val plan = remember(commandText, writeMode) {
        if (commandText.isBlank()) null else ExifToolEngine.parseCommand(commandText, writeMode)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ExifTool Command Runner",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = cardBorder
                ) {
                    Text(
                        text = if (isRealPerl) "Perl v${exiftoolVersion ?: "13"}" else "Kotlin Engine",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            OutlinedTextField(
                value = commandText,
                onValueChange = { commandText = it },
                placeholder = { Text("-Artist=\"Name\" -AllDates+=0:0:0 5:30:0 -gps:all=", fontFamily = FontFamily.Monospace) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ExifToolEngine.QUICK_RECIPES.forEach { recipe ->
                    MetadataChoicePill(
                        label = recipe.label,
                        selected = commandText.trim() == recipe.command,
                        onClick = { commandText = recipe.command }
                    )
                }
            }

            if (plan != null && !isRealPerl) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Dry-Run Preview (${selectedItems.size} item${if (selectedItems.size == 1) "" else "s"})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (plan.actions.isEmpty()) {
                            Text(
                                text = "No valid ExifTool arguments parsed yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            plan.actions.forEach { act ->
                                Text(
                                    text = "• $act",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        plan.warnings.forEach { warn ->
                            Text(
                                text = "! $warn",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            if (!lastOutput.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = lastOutput.take(2500),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val canRun = !isBusy && selectedItems.isNotEmpty() && commandText.isNotBlank() &&
                    (isRealPerl || plan?.isValid == true)
                Button(
                    onClick = { onExecute(commandText) },
                    enabled = canRun,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Run on ${selectedItems.size}")
                }
                if (commandText.isNotEmpty()) {
                    OutlinedButton(onClick = { commandText = "" }) {
                        Text("Clear")
                    }
                }
            }
        }
    }
}

@Composable
private fun ExifToolDateBatchCard(
    selectedItems: List<MediaItem>,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    isBusy: Boolean,
    onApplyIncremental: (Long, Long, String, ExifToolEngine.IncrementalSortOrder) -> Unit,
    onApplyFilenameDates: () -> Unit,
    onSyncFileMtimeToExif: () -> Unit,
    onSyncExifFromFileMtime: () -> Unit
) {
    val nowFormatted = remember { ExifToolEngine.formatExifDate(System.currentTimeMillis()) }
    var startDateText by remember { mutableStateOf(nowFormatted) }
    var stepSecondsText by remember { mutableStateOf("10") }
    var tzOffsetText by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(ExifToolEngine.IncrementalSortOrder.NAME_ASC) }

    val parsedStart = remember(startDateText, tzOffsetText) {
        ExifToolEngine.parseDateInput(startDateText, tzOffsetText)
    }
    val stepSeconds = stepSecondsText.trim().toLongOrNull()?.coerceAtLeast(1L) ?: 1L
    val filenameMatchCount = remember(selectedItems) {
        selectedItems.count { ExifToolEngine.parseDateFromFilename(it.name) != null }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Incremental Timestamp Sequencer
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
                    text = "Incremental Timestamps",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = startDateText,
                    onValueChange = { startDateText = it },
                    label = { Text("Start Date (YYYY:MM:DD HH:MM:SS)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = stepSecondsText,
                        onValueChange = { stepSecondsText = it },
                        label = { Text("Step (sec)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = tzOffsetText,
                        onValueChange = { tzOffsetText = it },
                        label = { Text("Offset (+05:30)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ExifToolEngine.IncrementalSortOrder.entries.forEach { order ->
                        MetadataChoicePill(
                            label = order.label,
                            selected = sortOrder == order,
                            onClick = { sortOrder = order }
                        )
                    }
                }
                if (parsedStart != null && selectedItems.isNotEmpty()) {
                    val endMs = parsedStart + (selectedItems.size - 1).coerceAtLeast(0) * stepSeconds * 1000L
                    Text(
                        text = "${ExifToolEngine.formatExifDate(parsedStart, tzOffsetText)} → ${ExifToolEngine.formatExifDate(endMs, tzOffsetText)}",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = {
                        parsedStart?.let { onApplyIncremental(it, stepSeconds, tzOffsetText, sortOrder) }
                    },
                    enabled = !isBusy && selectedItems.isNotEmpty() && parsedStart != null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Apply Sequence to ${selectedItems.size}")
                }
            }
        }

        // Filename & File Modified Time Sync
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
                    text = "Filename & Filesystem Sync",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FilledTonalButton(
                    onClick = onApplyFilenameDates,
                    enabled = !isBusy && filenameMatchCount > 0,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("DateTimeOriginal ← Filename ($filenameMatchCount/${selectedItems.size} matched)")
                }
                OutlinedButton(
                    onClick = onSyncFileMtimeToExif,
                    enabled = !isBusy && selectedItems.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("FileModifyDate ← EXIF Date")
                }
                OutlinedButton(
                    onClick = onSyncExifFromFileMtime,
                    enabled = !isBusy && selectedItems.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("EXIF Date ← FileModifyDate")
                }
            }
        }
    }
}

@Composable
private fun ExifToolCloneCard(
    allMedia: List<MediaItem>,
    selectedItems: List<MediaItem>,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    isBusy: Boolean,
    onClone: (
        source: MediaItem,
        camera: Boolean,
        date: Boolean,
        gps: Boolean,
        editorial: Boolean,
        keywords: Boolean,
        software: Boolean
    ) -> Unit
) {
    var sourceItem by remember { mutableStateOf<MediaItem?>(null) }
    var showSourcePicker by remember { mutableStateOf(false) }
    var copyCam by remember { mutableStateOf(true) }
    var copyDate by remember { mutableStateOf(false) }
    var copyGps by remember { mutableStateOf(true) }
    var copyEditorial by remember { mutableStateOf(true) }
    var copyKeywords by remember { mutableStateOf(true) }
    var copySoftware by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Copy Tags From File (-TagsFromFile)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Surface(
                onClick = { showSourcePicker = true },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = cardBorder,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val src = sourceItem
                    if (src != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(Uri.parse(src.uri))
                                .crossfade(false)
                                .build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                        Text(
                            text = src.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(22.dp))
                        Text(
                            text = "Select reference photo",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetadataChoicePill("Camera & Exposure", copyCam, { copyCam = !copyCam })
                MetadataChoicePill("GPS & Location", copyGps, { copyGps = !copyGps })
                MetadataChoicePill("Editorial", copyEditorial, { copyEditorial = !copyEditorial })
                MetadataChoicePill("Keywords & Rating", copyKeywords, { copyKeywords = !copyKeywords })
                MetadataChoicePill("Date & Time", copyDate, { copyDate = !copyDate })
                MetadataChoicePill("Software & Orient.", copySoftware, { copySoftware = !copySoftware })
            }

            Button(
                onClick = {
                    sourceItem?.let { src ->
                        onClone(src, copyCam, copyDate, copyGps, copyEditorial, copyKeywords, copySoftware)
                    }
                },
                enabled = !isBusy && sourceItem != null && selectedItems.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Clone to ${selectedItems.size} item(s)")
            }
        }
    }

    if (showSourcePicker) {
        MetadataMediaPickerSheet(
            allMedia = allMedia,
            initialSelectedUris = sourceItem?.let { setOf(it.uri) } ?: emptySet(),
            singleSelect = true,
            title = "Select Reference Photo",
            onDismiss = { showSourcePicker = false },
            onConfirm = { picked ->
                sourceItem = picked.firstOrNull()
                showSourcePicker = false
            }
        )
    }
}

@Composable
private fun ExifToolStripScrubCard(
    selectedItems: List<MediaItem>,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    isBusy: Boolean,
    onApplyInPlace: (MetadataEditPatch) -> Unit,
    onShareScrubbed: (MetadataPrivacyScrubber.ScrubOptions) -> Unit
) {
    var stripAll by remember { mutableStateOf(false) }
    var stripGps by remember { mutableStateOf(true) }
    var stripCamera by remember { mutableStateOf(false) }
    var stripDates by remember { mutableStateOf(false) }
    var stripNonExif by remember { mutableStateOf(false) }
    var preserveCopyright by remember { mutableStateOf(true) }
    var preserveOrientation by remember { mutableStateOf(true) }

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
                text = "Strip & Privacy Scrub (-all= / -gps:all=)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetadataChoicePill("Strip All (-all=)", stripAll, { stripAll = !stripAll })
                MetadataChoicePill("GPS (-gps:all=)", stripGps || stripAll, { stripGps = !stripGps })
                MetadataChoicePill("Camera & Serials", stripCamera || stripAll, { stripCamera = !stripCamera })
                MetadataChoicePill("Dates (-Time:all=)", stripDates || stripAll, { stripDates = !stripDates })
                MetadataChoicePill("XMP/IPTC/Comments", stripNonExif || stripAll, { stripNonExif = !stripNonExif })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Preserve Copyright", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = preserveCopyright, onCheckedChange = { preserveCopyright = it })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Preserve Orientation", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = preserveOrientation, onCheckedChange = { preserveOrientation = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        val patch = MetadataEditPatch(
                            clearGps = stripGps || stripAll,
                            stripAllMetadata = stripAll,
                            stripCameraIdentifiers = stripCamera,
                            stripDates = stripDates,
                            stripNonExifSegments = stripNonExif,
                            preserveCopyrightOnStrip = preserveCopyright,
                            preserveOrientationOnStrip = preserveOrientation,
                            writeMode = writeMode
                        )
                        onApplyInPlace(patch)
                    },
                    enabled = !isBusy && selectedItems.isNotEmpty() &&
                        (stripAll || stripGps || stripCamera || stripDates || stripNonExif),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Strip In-Place")
                }
                OutlinedButton(
                    onClick = {
                        onShareScrubbed(
                            MetadataPrivacyScrubber.ScrubOptions(
                                stripGps = stripGps || stripAll,
                                stripCameraIdentifiers = stripCamera || stripAll,
                                stripDates = stripDates || stripAll,
                                preserveCopyright = preserveCopyright
                            )
                        )
                    },
                    enabled = !isBusy && selectedItems.isNotEmpty()
                ) {
                    Icon(Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share Copy")
                }
            }
        }
    }
}

@Composable
private fun ExifToolGpxGeotagCard(
    selectedItems: List<MediaItem>,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    isBusy: Boolean,
    onApplyGpx: (List<ExifToolEngine.GpxTrackPoint>, Long, Long) -> Unit
) {
    val context = LocalContext.current
    var trackPoints by remember { mutableStateOf<List<ExifToolEngine.GpxTrackPoint>>(emptyList()) }
    var gpxFileName by remember { mutableStateOf("") }
    var maxGapMinutes by remember { mutableStateOf("60") }
    var clockOffsetSec by remember { mutableStateOf("0") }

    val gpxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val xml = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull().orEmpty()
            val parsed = ExifToolEngine.parseGpxTrack(xml)
            trackPoints = parsed
            gpxFileName = uri.lastPathSegment?.substringAfterLast('/') ?: "track.gpx"
            Toast.makeText(context, "Loaded ${parsed.size} GPX trackpoint(s)", Toast.LENGTH_SHORT).show()
        }
    }

    val maxGapSec = (maxGapMinutes.trim().toLongOrNull() ?: 60L).coerceAtLeast(1L) * 60L
    val offsetSec = clockOffsetSec.trim().toLongOrNull() ?: 0L
    val matchedCount = remember(selectedItems, trackPoints, maxGapSec, offsetSec) {
        if (trackPoints.isEmpty()) 0
        else selectedItems.count { item ->
            ExifToolEngine.matchTimestampToGpx(item.dateTakenMillis, trackPoints, maxGapSec, offsetSec) != null
        }
    }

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
                text = "GPX Track Geotagging (-geotag)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedButton(
                onClick = { gpxLauncher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "*/*")) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (gpxFileName.isBlank()) "Load .gpx Track File" else "$gpxFileName (${trackPoints.size} pts)")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = maxGapMinutes,
                    onValueChange = { maxGapMinutes = it },
                    label = { Text("Max Gap (min)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = clockOffsetSec,
                    onValueChange = { clockOffsetSec = it },
                    label = { Text("Clock Offset (s)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            if (trackPoints.isNotEmpty()) {
                Text(
                    text = "Matched $matchedCount/${selectedItems.size} selected item(s) within ${maxGapMinutes}m",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = { onApplyGpx(trackPoints, maxGapSec, offsetSec) },
                enabled = !isBusy && trackPoints.isNotEmpty() && selectedItems.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.AddLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Geotag Selected Items")
            }
        }
    }
}

@Composable
private fun ExifToolSidecarAndExportCard(
    selectedItems: List<MediaItem>,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    isBusy: Boolean,
    onExportJson: (grouped: Boolean) -> Unit,
    onExportCsv: () -> Unit,
    onBatchExportXmp: (ai: Boolean, notes: Boolean, faces: Boolean) -> Unit,
    onBatchImportXmp: () -> Unit,
    onBatchBakeTakeout: () -> Unit
) {
    var includeAi by remember { mutableStateOf(true) }
    var includeNotes by remember { mutableStateOf(true) }
    var includeFaces by remember { mutableStateOf(true) }
    var includeGroups by remember { mutableStateOf(true) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    text = "Export Metadata (-json / -csv)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Group prefixes (-G1)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = includeGroups, onCheckedChange = { includeGroups = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { onExportJson(includeGroups) },
                        enabled = !isBusy && selectedItems.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export JSON")
                    }
                    FilledTonalButton(
                        onClick = onExportCsv,
                        enabled = !isBusy && selectedItems.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export CSV")
                    }
                }
            }
        }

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
                    text = "Sidecar .xmp & Google Takeout Sync",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetadataChoicePill("AI Tags", includeAi, { includeAi = !includeAi })
                    MetadataChoicePill("Notes", includeNotes, { includeNotes = !includeNotes })
                    MetadataChoicePill("Face Regions", includeFaces, { includeFaces = !includeFaces })
                }
                Button(
                    onClick = { onBatchExportXmp(includeAi, includeNotes, includeFaces) },
                    enabled = !isBusy && selectedItems.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.InsertDriveFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export .xmp Sidecars (${selectedItems.size})")
                }
                OutlinedButton(
                    onClick = onBatchImportXmp,
                    enabled = !isBusy && selectedItems.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Import .xmp → Embedded EXIF")
                }
                OutlinedButton(
                    onClick = onBatchBakeTakeout,
                    enabled = !isBusy && selectedItems.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Bake Google Takeout .json → EXIF/XMP")
                }
            }
        }
    }
}

@Composable
private fun ExifToolPresetsManagerCard(
    selectedItems: List<MediaItem>,
    writeMode: MetadataWriteMode,
    cardBorder: BorderStroke,
    isBusy: Boolean,
    onApplyPreset: (MetadataPreset) -> Unit
) {
    val context = LocalContext.current
    var presets by remember { mutableStateOf(MetadataPresetStore.loadPresets(context)) }
    var showCreateDialog by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = cardBorder
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Metadata Presets",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FilledTonalButton(
                    onClick = { showCreateDialog = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New")
                }
            }

            if (presets.isEmpty()) {
                Text(
                    text = "No presets saved yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                presets.forEach { preset ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val summaryParts = listOfNotNull(
                                    preset.author.takeIf { it.isNotBlank() },
                                    preset.copyright.takeIf { it.isNotBlank() },
                                    preset.keywords.takeIf { it.isNotEmpty() }?.joinToString(", "),
                                    preset.rating?.let { "$it★" }
                                )
                                if (summaryParts.isNotEmpty()) {
                                    Text(
                                        text = summaryParts.joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    onClick = { onApplyPreset(preset) },
                                    enabled = !isBusy && selectedItems.isNotEmpty()
                                ) {
                                    Text("Apply")
                                }
                                IconButton(
                                    onClick = {
                                        MetadataPresetStore.deletePreset(context, preset.id)
                                        presets = MetadataPresetStore.loadPresets(context)
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete preset", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        var author by remember { mutableStateOf("") }
        var copyright by remember { mutableStateOf("") }
        var keywords by remember { mutableStateOf("") }
        var make by remember { mutableStateOf("") }
        var model by remember { mutableStateOf("") }
        var rating by remember { mutableStateOf<Int?>(null) }

        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("New Metadata Preset") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Preset Name") }, singleLine = true)
                    OutlinedTextField(value = author, onValueChange = { author = it }, label = { Text("Author / Artist") }, singleLine = true)
                    OutlinedTextField(value = copyright, onValueChange = { copyright = it }, label = { Text("Copyright") }, singleLine = true)
                    OutlinedTextField(value = keywords, onValueChange = { keywords = it }, label = { Text("Keywords (comma-separated)") }, singleLine = true)
                    OutlinedTextField(value = make, onValueChange = { make = it }, label = { Text("Camera Make (optional)") }, singleLine = true)
                    OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Camera Model (optional)") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Rating:", style = MaterialTheme.typography.labelLarge)
                        (1..5).forEach { s ->
                            IconButton(onClick = { rating = if (rating == s) null else s }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    Icons.Default.Star,
                                    contentDescription = "$s stars",
                                    tint = if ((rating ?: 0) >= s) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanName = name.trim()
                        if (cleanName.isNotEmpty()) {
                            MetadataPresetStore.savePreset(
                                context,
                                MetadataPreset(
                                    name = cleanName,
                                    author = author.trim(),
                                    copyright = copyright.trim(),
                                    keywords = keywords.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                                    rating = rating,
                                    make = make.trim(),
                                    model = model.trim()
                                )
                            )
                            presets = MetadataPresetStore.loadPresets(context)
                            showCreateDialog = false
                        }
                    },
                    enabled = name.isNotBlank()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MetadataMediaPickerSheet(
    allMedia: List<MediaItem>,
    initialSelectedUris: Set<String>,
    singleSelect: Boolean = false,
    title: String = "Select Media",
    onDismiss: () -> Unit,
    onConfirm: (List<MediaItem>) -> Unit
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var selectedMetaFilter by remember { mutableStateOf<String?>(null) }
    var metaFilteredUris by remember { mutableStateOf<Set<String>?>(null) }
    var selectedUris by remember { mutableStateOf(initialSelectedUris) }

    LaunchedEffect(selectedMetaFilter, allMedia) {
        metaFilteredUris = when (selectedMetaFilter) {
            null -> null
            "LATEST" -> allMedia.take(24).map { it.uri }.toSet()
            else -> {
                val bucket = runCatching {
                    UnifiedMetadataStore.AuditFilterBucket.valueOf(selectedMetaFilter!!)
                }.getOrNull()
                if (bucket == null) null else withContext(Dispatchers.IO) {
                    UnifiedMetadataStore.getInstance(context).queryUrisForAuditBucket(bucket).toSet()
                }
            }
        }
    }

    val folders = remember(allMedia) {
        allMedia.map { it.relativePath.trim('/').ifBlank { "Root" } }
            .distinct()
            .sortedBy { it.lowercase(Locale.ROOT) }
    }

    val filtered = remember(allMedia, search, selectedFolder, metaFilteredUris) {
        val q = search.trim().lowercase(Locale.ROOT)
        val allowedUris = metaFilteredUris
        allMedia.filter { item ->
            val metaMatch = allowedUris == null || item.uri in allowedUris
            val folder = item.relativePath.trim('/').ifBlank { "Root" }
            val folderMatch = selectedFolder == null || folder == selectedFolder
            val qMatch = q.isEmpty() || item.name.lowercase(Locale.ROOT).contains(q) || folder.lowercase(Locale.ROOT).contains(q)
            metaMatch && folderMatch && qMatch
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "$title (${selectedUris.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!singleSelect) {
                        TextButton(onClick = {
                            selectedUris = if (selectedUris.size == filtered.size && filtered.isNotEmpty()) {
                                emptySet()
                            } else {
                                filtered.map { it.uri }.toSet()
                            }
                        }) {
                            Text(if (selectedUris.size == filtered.size && filtered.isNotEmpty()) "Clear" else "Select All")
                        }
                    }
                    Button(
                        onClick = {
                            val map = allMedia.associateBy { it.uri }
                            onConfirm(selectedUris.mapNotNull { map[it] })
                        },
                        enabled = selectedUris.isNotEmpty()
                    ) {
                        Text("Done")
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search filename or folder…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (search.isNotEmpty()) {
                        IconButton(onClick = { search = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val metaFilters = listOf(
                    null to "All",
                    "LATEST" to "Latest",
                    UnifiedMetadataStore.AuditFilterBucket.MISSING_DATE.name to "No Date",
                    UnifiedMetadataStore.AuditFilterBucket.WITH_GPS.name to "Has GPS",
                    UnifiedMetadataStore.AuditFilterBucket.WITH_SIDECAR.name to ".xmp",
                    UnifiedMetadataStore.AuditFilterBucket.WITH_TAKEOUT.name to "Takeout",
                    UnifiedMetadataStore.AuditFilterBucket.CONFLICTS.name to "Conflicts"
                )
                metaFilters.forEach { (key, label) ->
                    MetadataChoicePill(
                        label = label,
                        selected = selectedMetaFilter == key,
                        onClick = { selectedMetaFilter = if (selectedMetaFilter == key) null else key }
                    )
                }
            }

            if (folders.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MetadataChoicePill("All (${allMedia.size})", selectedFolder == null, { selectedFolder = null })
                    folders.take(30).forEach { folder ->
                        val shortName = folder.substringAfterLast('/')
                        MetadataChoicePill(
                            label = shortName,
                            selected = selectedFolder == folder,
                            onClick = { selectedFolder = if (selectedFolder == folder) null else folder }
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(filtered, key = { it.uri }) { item ->
                    val isSelected = item.uri in selectedUris
                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable {
                                selectedUris = if (singleSelect) {
                                    setOf(item.uri)
                                } else if (isSelected) {
                                    selectedUris - item.uri
                                } else {
                                    selectedUris + item.uri
                                }
                            }
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(Uri.parse(item.uri))
                                .crossfade(false)
                                .build(),
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.35f))
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.inverseSurface,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(5.dp)
                                    .size(22.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RawTagEditDialog(
    initialKey: String = "",
    initialValue: String = "",
    isXmpDefault: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (key: String, value: String?, isXmp: Boolean) -> Unit
) {
    var tagKey by remember { mutableStateOf(initialKey) }
    var tagValue by remember { mutableStateOf(initialValue) }
    var isXmp by remember { mutableStateOf(isXmpDefault || initialKey.contains(':')) }
    var catalogSearch by remember { mutableStateOf("") }

    val matchingCatalog = remember(catalogSearch) {
        val q = catalogSearch.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) ExifToolEngine.WRITABLE_TAG_CATALOG.take(16)
        else ExifToolEngine.WRITABLE_TAG_CATALOG.filter {
            it.key.lowercase(Locale.ROOT).contains(q) ||
                it.displayName.lowercase(Locale.ROOT).contains(q) ||
                it.category.label.lowercase(Locale.ROOT).contains(q)
        }.take(20)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialKey.isBlank()) "Add / Set EXIF or XMP Tag" else "Edit Tag") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (initialKey.isBlank()) {
                    OutlinedTextField(
                        value = catalogSearch,
                        onValueChange = { catalogSearch = it },
                        label = { Text("Search ExifTool tag catalog") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 150.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(matchingCatalog, key = { it.key }) { spec ->
                            Surface(
                                onClick = {
                                    tagKey = spec.key
                                    isXmp = spec.isXmp
                                    if (tagValue.isBlank()) tagValue = ""
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (tagKey == spec.key) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = spec.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (tagKey == spec.key) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = spec.key,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (tagKey == spec.key) MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = tagKey,
                    onValueChange = {
                        tagKey = it
                        if (it.contains(':')) isXmp = true
                    },
                    label = { Text("Tag Key (e.g. Make, LensModel, xmp:Label)") },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = tagValue,
                    onValueChange = { tagValue = it },
                    label = { Text("Value (leave blank to delete tag)") },
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetadataChoicePill("EXIF", !isXmp, { isXmp = false })
                    MetadataChoicePill("XMP", isXmp, { isXmp = true })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanKey = tagKey.trim()
                    if (cleanKey.isNotEmpty()) {
                        onSave(cleanKey, tagValue.trim().ifEmpty { null }, isXmp)
                    }
                },
                enabled = tagKey.isNotBlank()
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            Row {
                if (initialKey.isNotBlank()) {
                    TextButton(onClick = { onSave(tagKey.trim(), null, isXmp) }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
