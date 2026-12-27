package com.amresalehin.emregallery.studio.datefixer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.TimeZone
import com.amresalehin.emregallery.core.ui.PredictiveBackSubScreenContainer
import com.amresalehin.emregallery.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emregallery.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emregallery.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emregallery.gallery.home.HomeFastScrollbar
import com.amresalehin.emregallery.studio.batchorganizer.FileToolTextField
import com.amresalehin.emregallery.studio.batchorganizer.ToolMediaThumbnail
import com.amresalehin.emregallery.studio.batchorganizer.buildAlphaFastScrollSections

private enum class PreviewFilter(val label: String) {
    ALL("All"),
    CHANGES("Changes"),
    UNCHANGED("Unchanged"),
    MISSING("No date")
}

@Composable
internal fun DateFixerPreviewDialog(
    title: String,
    items: List<DateFixerPreviewItem>,
    onUpdateItems: (List<DateFixerPreviewItem>) -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit
) {
    var filter by remember { mutableStateOf(PreviewFilter.ALL) }
    var editingItem by remember { mutableStateOf<DateFixerPreviewItem?>(null) }

    val visibleItems = remember(items, filter) {
        when (filter) {
            PreviewFilter.ALL -> items
            PreviewFilter.CHANGES -> items.filter { it.hasChange }
            PreviewFilter.UNCHANGED -> items.filter { it.afterEpochMillis != null && !it.hasChange }
            PreviewFilter.MISSING -> items.filter { it.afterEpochMillis == null }
        }
    }
    val selectedCount = remember(items) { items.count { it.selected && it.canApply } }
    val allSelected = remember(visibleItems) {
        visibleItems.any { it.canApply } && visibleItems.filter { it.canApply }.all { it.selected }
    }

    PredictiveBackSubScreenContainer(enabled = true, onBack = onDismiss) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = title,
                onBack = onDismiss,
                actions = {
                    IconButton(
                        onClick = {
                            val visibleIds = visibleItems.map { it.id }.toSet()
                            onUpdateItems(items.map { item ->
                                if (item.id in visibleIds && item.canApply) {
                                    item.copy(selected = !allSelected)
                                } else item
                            })
                        }
                    ) {
                        Icon(
                            imageVector = if (allSelected) Icons.Outlined.Deselect else Icons.Outlined.SelectAll,
                            contentDescription = "Toggle all",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 4.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    ) {
                        Text("Cancel")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onApply,
                        enabled = selectedCount > 0,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    ) {
                        Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Apply ($selectedCount)")
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                FileToolScrollableChoicePillRow(
                    options = PreviewFilter.entries,
                    selectedOption = filter,
                    labelFor = { f ->
                        val count = when (f) {
                            PreviewFilter.ALL -> items.size
                            PreviewFilter.CHANGES -> items.count { it.hasChange }
                            PreviewFilter.UNCHANGED -> items.count { it.afterEpochMillis != null && !it.hasChange }
                            PreviewFilter.MISSING -> items.count { it.afterEpochMillis == null }
                        }
                        "${f.label} ($count)"
                    },
                    onSelect = { filter = it }
                )
            }

            if (visibleItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No matching files",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                val listState = rememberLazyListState()
                val previewSections = remember(visibleItems) {
                    buildAlphaFastScrollSections(visibleItems) { it.displayName }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(visibleItems, key = { it.id }) { item ->
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            tonalElevation = 2.dp,
                            shadowElevation = 3.5.dp,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = item.canApply) {
                                        onUpdateItems(items.map {
                                            if (it.id == item.id) it.copy(selected = !it.selected) else it
                                        })
                                    }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = item.selected && item.canApply,
                                    enabled = item.canApply,
                                    onCheckedChange = { checked ->
                                        onUpdateItems(items.map {
                                            if (it.id == item.id) it.copy(selected = checked) else it
                                        })
                                    }
                                )
                                ToolMediaThumbnail(
                                    path = item.filePath,
                                    contentDescription = item.displayName,
                                    size = 46.dp
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = item.displayName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.weight(1f, fill = false).basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                                        ) {
                                            Text(
                                                text = item.sourceKind.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "${DateFixerEngine.formatDisplayDate(item.beforeEpochMillis)} -> ${DateFixerEngine.formatDisplayDate(item.afterEpochMillis)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (item.hasChange) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    if (item.matchedDetail.isNotBlank()) {
                                        Text(
                                            text = item.matchedDetail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                    }
                                }
                                IconButton(onClick = { editingItem = item }) {
                                    Icon(
                                        Icons.Outlined.Edit,
                                        contentDescription = "Edit date",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                HomeFastScrollbar(
                    listState = listState,
                    topContentPadding = 4.dp,
                    bottomContentPadding = 16.dp,
                    thumbColor = MaterialTheme.colorScheme.primary,
                    previewSections = previewSections
                )
                }
            }
        }
    }
    }

    editingItem?.let { current ->
        SingleFileDateEditDialog(
            item = current,
            onSave = { newEpoch, writeMeta ->
                onUpdateItems(items.map {
                    if (it.id == current.id) {
                        it.copy(
                            afterEpochMillis = newEpoch,
                            sourceKind = DateSourceKind.MANUAL,
                            matchedDetail = "Manual override",
                            selected = true,
                            willWriteMetadata = writeMeta,
                            error = null
                        )
                    } else it
                })
                editingItem = null
            },
            onDismiss = { editingItem = null }
        )
    }
}

@Composable
private fun SingleFileDateEditDialog(
    item: DateFixerPreviewItem,
    onSave: (Long, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var dateText by remember(item) {
        mutableStateOf(DateFixerEngine.formatDisplayDate(item.afterEpochMillis ?: item.beforeEpochMillis))
    }
    var writeMeta by remember(item) { mutableStateOf(item.willWriteMetadata) }
    val parsed = remember(dateText) { DateFixerEngine.parseUserDateInput(dateText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = item.displayName,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FileToolTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    label = { Text("YYYY-MM-DD HH:mm:ss") },
                    singleLine = true,
                    isError = parsed == null,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Write EXIF / QuickTime", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = writeMeta, onCheckedChange = { writeMeta = it })
                }
            }
        },
        confirmButton = {
            Button(
                enabled = parsed != null,
                onClick = { parsed?.let { onSave(it, writeMeta) } },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text("Cancel") }
        }
    )
}

@Composable
internal fun DateFixerFilterDialog(
    current: DateFixerFilterConfig,
    onSave: (DateFixerFilterConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var images by remember { mutableStateOf(current.includeImages) }
    var videos by remember { mutableStateOf(current.includeVideos) }
    var pdfs by remember { mutableStateOf(current.includePdfs) }
    var others by remember { mutableStateOf(current.includeOtherFiles) }
    var recursive by remember { mutableStateOf(current.recursive) }
    var onlyMissingExif by remember { mutableStateOf(current.onlyMissingExif) }
    var useExifTool by remember { mutableStateOf(current.useExifTool) }
    var writeMeta by remember { mutableStateOf(current.writeMetadataTags) }
    var writeOffsetGps by remember { mutableStateOf(current.writeExifOffsetAndGpsTime) }
    var includePat by remember { mutableStateOf(current.includePattern) }
    var excludePat by remember { mutableStateOf(current.excludePattern) }
    var minDeltaText by remember { mutableStateOf(current.minDeltaSeconds.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Filters & Engine") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DateFixerOutlinedPillRow {
                    DateFixerChoicePill(label = "Images", selected = images, onClick = { images = !images })
                    DateFixerChoicePill(label = "Videos", selected = videos, onClick = { videos = !videos })
                    DateFixerChoicePill(label = "PDF", selected = pdfs, onClick = { pdfs = !pdfs })
                    DateFixerChoicePill(label = "Other", selected = others, onClick = { others = !others })
                }

                FileToolTextField(
                    value = includePat,
                    onValueChange = { includePat = it },
                    label = { Text("Include (*.jpg, IMG_*, /regex/)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FileToolTextField(
                    value = excludePat,
                    onValueChange = { excludePat = it },
                    label = { Text("Exclude (Screenshot*, *.tmp)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FileToolTextField(
                    value = minDeltaText,
                    onValueChange = { minDeltaText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Min delta (seconds)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                ToggleRow("Include subfolders", recursive) { recursive = it }
                ToggleRow("Only files missing metadata", onlyMissingExif) { onlyMissingExif = it }
                ToggleRow("Use ExifTool", useExifTool) { useExifTool = it }
                ToggleRow("Write EXIF / QuickTime tags", writeMeta) { writeMeta = it }
                ToggleRow("Write EXIF offset & GPS time", writeOffsetGps) { writeOffsetGps = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        current.copy(
                            includeImages = images,
                            includeVideos = videos,
                            includePdfs = pdfs,
                            includeOtherFiles = others,
                            recursive = recursive,
                            includePattern = includePat.trim(),
                            excludePattern = excludePat.trim(),
                            minDeltaSeconds = minDeltaText.toLongOrNull() ?: 2L,
                            onlyMissingExif = onlyMissingExif,
                            useExifTool = useExifTool,
                            writeMetadataTags = writeMeta,
                            writeExifOffsetAndGpsTime = writeOffsetGps
                        )
                    )
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text("Cancel") }
        }
    )
}

@Composable
internal fun DateFixerFilenameConfigDialog(
    initial: FilenameParseConfig,
    savedPatterns: List<FilenamePatternRule>,
    onSaveCustomPattern: (FilenamePatternRule) -> Unit,
    onDeleteCustomPattern: (String) -> Unit,
    onRunPreview: (FilenameParseConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var multiFormat by remember { mutableStateOf(initial.multiFormatMode) }
    var enabledIds by remember { mutableStateOf(initial.enabledBuiltInIds) }
    var customFormat by remember { mutableStateOf(initial.customDateFormat) }
    var customRegex by remember { mutableStateOf(initial.customRegex) }
    var writeMeta by remember { mutableStateOf(initial.writeMetadata) }
    var writeOffsetGps by remember { mutableStateOf(initial.writeExifOffsetAndGpsTime) }
    var testSample by remember { mutableStateOf("IMG_20240512_143022.jpg") }

    val liveConfig = remember(
        multiFormat, enabledIds, savedPatterns, customRegex, customFormat, writeMeta, writeOffsetGps
    ) {
        initial.copy(
            multiFormatMode = multiFormat,
            enabledBuiltInIds = enabledIds,
            customPatterns = savedPatterns,
            customRegex = customRegex.trim(),
            customDateFormat = customFormat.trim(),
            writeMetadata = writeMeta,
            writeExifOffsetAndGpsTime = writeOffsetGps
        )
    }
    val testResult = remember(testSample, liveConfig) {
        DateFixerFilenameParser.parse(testSample, liveConfig)
    }

    val builtIns = listOf(
        FilenameParseConfig.ID_CAMERA to "Camera",
        FilenameParseConfig.ID_SEPARATED to "ISO / Telegram",
        FilenameParseConfig.ID_WHATSAPP to "WhatsApp",
        FilenameParseConfig.ID_SNAPCHAT to "Snapchat",
        FilenameParseConfig.ID_UNIX to "Unix",
        FilenameParseConfig.ID_DATE_ONLY to "Date only"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Parse from Filename") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToggleRow("Multi-format mode", multiFormat) { multiFormat = it }

                DateFixerOutlinedPillRow {
                    builtIns.forEach { (id, label) ->
                        val selected = id in enabledIds
                        DateFixerChoicePill(
                            label = label,
                            selected = selected,
                            onClick = {
                                enabledIds = if (multiFormat) {
                                    if (selected) enabledIds - id else enabledIds + id
                                } else {
                                    setOf(id)
                                }
                            }
                        )
                    }
                }

                FileToolTextField(
                    value = customFormat,
                    onValueChange = {
                        customFormat = it
                        if (customRegex.isBlank() && it.isNotBlank()) {
                            customRegex = DateFixerFilenameParser.buildRegexFromDateFormat(it)
                        }
                    },
                    label = { Text("Custom format (e.g. yyyyMMdd_HHmmss)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FileToolTextField(
                    value = customRegex,
                    onValueChange = { customRegex = it },
                    label = { Text("Custom regex") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (customFormat.isNotBlank() && customRegex.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            customRegex = DateFixerFilenameParser.buildRegexFromDateFormat(customFormat)
                        }) { Text("Auto regex") }
                        TextButton(onClick = {
                            onSaveCustomPattern(
                                FilenamePatternRule(
                                    name = customFormat.trim(),
                                    regex = customRegex.trim(),
                                    dateFormat = customFormat.trim()
                                )
                            )
                        }) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save pattern")
                        }
                    }
                }

                if (savedPatterns.isNotEmpty()) {
                    savedPatterns.forEach { rule ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${rule.name} (${rule.dateFormat})",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE),
                                maxLines = 1,
                                softWrap = false
                            )
                            IconButton(
                                onClick = { onDeleteCustomPattern(rule.id) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                FileToolTextField(
                    value = testSample,
                    onValueChange = { testSample = it },
                    label = { Text("Test filename") },
                    singleLine = true,
                    supportingText = {
                        Text(
                            if (testResult != null) {
                                "${DateFixerEngine.formatDisplayDate(testResult.epochMillis)} (${testResult.patternName})"
                            } else "No match"
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                ToggleRow("Write EXIF / QuickTime", writeMeta) { writeMeta = it }
                ToggleRow("Write offset & GPS time", writeOffsetGps) { writeOffsetGps = it }
            }
        },
        confirmButton = {
            Button(
                onClick = { onRunPreview(liveConfig) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Preview") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text("Cancel") }
        }
    )
}

@Composable
internal fun DateFixerManualEditDialog(
    initial: ManualEditConfig,
    onRunPreview: (ManualEditConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var mode by remember { mutableStateOf(initial.mode) }
    var dateText by remember { mutableStateOf(DateFixerEngine.formatDisplayDate(initial.baseEpochMillis)) }
    var stepAmountText by remember { mutableStateOf(initial.stepAmount.toString()) }
    var stepUnit by remember { mutableStateOf(initial.stepUnit) }
    var offDays by remember { mutableStateOf(initial.offsetDays.toString()) }
    var offHours by remember { mutableStateOf(initial.offsetHours.toString()) }
    var offMins by remember { mutableStateOf(initial.offsetMinutes.toString()) }
    var offSecs by remember { mutableStateOf(initial.offsetSeconds.toString()) }
    var writeMeta by remember { mutableStateOf(initial.writeMetadata) }

    val parsedBase = remember(dateText) { DateFixerEngine.parseUserDateInput(dateText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Edit Dates Manually") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FileToolScrollableChoicePillRow(
                    options = ManualEditMode.entries,
                    selectedOption = mode,
                    labelFor = { it.label },
                    onSelect = { mode = it }
                )

                when (mode) {
                    ManualEditMode.SINGLE_DATE, ManualEditMode.INCREMENT_STEP -> {
                        FileToolTextField(
                            value = dateText,
                            onValueChange = { dateText = it },
                            label = { Text("Start date (YYYY-MM-DD HH:mm:ss)") },
                            singleLine = true,
                            isError = parsedBase == null,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (mode == ManualEditMode.INCREMENT_STEP) {
                            FileToolTextField(
                                value = stepAmountText,
                                onValueChange = { stepAmountText = it.filter { ch -> ch.isDigit() || ch == '-' } },
                                label = { Text("Step amount") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            FileToolScrollableChoicePillRow(
                                options = IncrementUnit.entries,
                                selectedOption = stepUnit,
                                labelFor = { it.label },
                                onSelect = { stepUnit = it }
                            )
                        }
                    }
                    ManualEditMode.TIME_OFFSET -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FileToolTextField(
                                value = offDays,
                                onValueChange = { offDays = it.filter { ch -> ch.isDigit() || ch == '-' } },
                                label = { Text("Days") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            FileToolTextField(
                                value = offHours,
                                onValueChange = { offHours = it.filter { ch -> ch.isDigit() || ch == '-' } },
                                label = { Text("Hours") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FileToolTextField(
                                value = offMins,
                                onValueChange = { offMins = it.filter { ch -> ch.isDigit() || ch == '-' } },
                                label = { Text("Minutes") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            FileToolTextField(
                                value = offSecs,
                                onValueChange = { offSecs = it.filter { ch -> ch.isDigit() || ch == '-' } },
                                label = { Text("Seconds") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    ManualEditMode.ONE_BY_ONE -> Unit
                }

                ToggleRow("Write EXIF / QuickTime", writeMeta) { writeMeta = it }
            }
        },
        confirmButton = {
            Button(
                enabled = (mode != ManualEditMode.SINGLE_DATE && mode != ManualEditMode.INCREMENT_STEP) || parsedBase != null,
                onClick = {
                    onRunPreview(
                        initial.copy(
                            mode = mode,
                            baseEpochMillis = parsedBase ?: initial.baseEpochMillis,
                            stepAmount = stepAmountText.toLongOrNull() ?: 1L,
                            stepUnit = stepUnit,
                            offsetDays = offDays.toIntOrNull() ?: 0,
                            offsetHours = offHours.toIntOrNull() ?: 0,
                            offsetMinutes = offMins.toIntOrNull() ?: 0,
                            offsetSeconds = offSecs.toIntOrNull() ?: 0,
                            writeMetadata = writeMeta
                        )
                    )
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Preview") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text("Cancel") }
        }
    )
}

@Composable
internal fun DateFixerUtcConfigDialog(
    initial: UtcConversionConfig,
    onRunPreview: (UtcConversionConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var strategy by remember { mutableStateOf(initial.strategy) }
    var tzId by remember { mutableStateOf(initial.fallbackTimeZoneId.ifBlank { TimeZone.getDefault().id }) }
    var updateOffset by remember { mutableStateOf(initial.updateExifOffsetTag) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("UTC Date Conversion") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FileToolScrollableChoicePillRow(
                    options = UtcConversionStrategy.entries,
                    selectedOption = strategy,
                    labelFor = { it.label },
                    onSelect = { strategy = it }
                )
                if (strategy == UtcConversionStrategy.AUTO || strategy == UtcConversionStrategy.MANUAL_TIMEZONE) {
                    FileToolTextField(
                        value = tzId,
                        onValueChange = { tzId = it },
                        label = { Text("Timezone (e.g. Asia/Kolkata, UTC)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                ToggleRow("Update EXIF offset tag", updateOffset) { updateOffset = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onRunPreview(
                        initial.copy(
                            strategy = strategy,
                            fallbackTimeZoneId = tzId.trim(),
                            updateExifOffsetTag = updateOffset
                        )
                    )
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Preview") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text("Cancel") }
        }
    )
}

@Composable
internal fun DateFixerCreationOrderDialog(
    initial: CreationOrderConfig,
    onRunPreview: (CreationOrderConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var direction by remember { mutableStateOf(initial.direction) }
    var useMeta by remember { mutableStateOf(initial.useMetadataDateIfAvailable) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Fix Creation Date Order") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FileToolScrollableChoicePillRow(
                    options = CreationOrderDirection.entries,
                    selectedOption = direction,
                    labelFor = { it.label },
                    onSelect = { direction = it }
                )
                ToggleRow("Sort by EXIF/QuickTime date", useMeta) { useMeta = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onRunPreview(initial.copy(direction = direction, useMetadataDateIfAvailable = useMeta))
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Preview") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text("Cancel") }
        }
    )
}

@Composable
internal fun DateFixerArchivePickerDialog(
    initialPath: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var currentDir by remember(initialPath) {
        val f = File(initialPath)
        mutableStateOf(if (f.isDirectory) f else (f.parentFile ?: DateFixerEngine.defaultStorageRoot()))
    }
    val children = remember(currentDir) {
        currentDir.listFiles()
            ?.filter { !it.name.startsWith(".") && (it.isDirectory || it.extension.equals("zip", true)) }
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .orEmpty()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Select Archive or Folder") },
        text = {
            Column(modifier = Modifier.heightIn(max = 420.dp)) {
                Text(
                    text = currentDir.absolutePath,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
                Spacer(Modifier.height(8.dp))
                val archiveListState = rememberLazyListState()
                Box(modifier = Modifier.weight(1f, fill = false).fillMaxWidth()) {
                LazyColumn(
                    state = archiveListState,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    currentDir.parentFile?.let { parent ->
                        item(key = "..") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { currentDir = parent }
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Text("..", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    items(children, key = { it.absolutePath }) { entry ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (entry.isDirectory) currentDir = entry else onSelect(entry.absolutePath)
                                }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Archive,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    }
                }
                HomeFastScrollbar(
                    listState = archiveListState,
                    topContentPadding = 2.dp,
                    bottomContentPadding = 2.dp,
                    thumbColor = MaterialTheme.colorScheme.primary
                )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSelect(currentDir.absolutePath) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) { Text("Use Folder") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text("Cancel") }
        }
    )
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun DateFixerOutlinedPillRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
    ) {
        CenteredScrollablePillRow(
            modifier = Modifier.fillMaxSize(),
            rowModifier = Modifier.fillMaxHeight(),
            spacing = 4.dp,
            contentPadding = PaddingValues(3.dp),
            outlinedRow = false,
            content = content
        )
    }
}

@Composable
internal fun DateFixerChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxHeight()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
            if (trailingIcon != null) {
                Icon(trailingIcon, contentDescription = null, modifier = Modifier.size(14.dp))
            }
        }
    }
}
