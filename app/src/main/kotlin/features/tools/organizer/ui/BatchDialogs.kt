package com.amresalehin.emre.batchorganizer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.*
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Archive
import com.amresalehin.emre.files.rclone.RcloneEngine
import com.amresalehin.emre.files.rclone.RcloneRemote
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.amresalehin.emre.core.ui.PredictiveBackSubScreenContainer
import com.amresalehin.emre.files.explorer.CenteredScrollablePillRow
import com.amresalehin.emre.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.files.duplicates.FolderPickerDialog
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastScrollbar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatchPresetEditorDialog(
    initialPreset: BatchPreset,
    onSave: (BatchPreset) -> Unit,
    onSaveAndPreview: (BatchPreset) -> Unit,
    onDismiss: () -> Unit,
    titleOverride: String? = null,
    lockActionType: Boolean = false,
    enableBackHandler: Boolean = true,
    isBusy: Boolean = false,
    busyProgress: Float = 0f
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val defaultRoot = remember { Environment.getExternalStorageDirectory().absolutePath }

    var name by remember { mutableStateOf(initialPreset.name) }
    var actionType by remember { mutableStateOf(initialPreset.actionType) }
    var sourceType by remember { mutableStateOf(initialPreset.sourceType) }
    var sourceFolders by remember { mutableStateOf(initialPreset.sourceFolders) }
    var smbSourceRemoteName by remember { mutableStateOf(initialPreset.smbSourceRemoteName) }
    var smbSourceRemotePath by remember { mutableStateOf(initialPreset.smbSourceRemotePath) }
    var filter by remember { mutableStateOf(initialPreset.filter) }
    var renameConfig by remember { mutableStateOf(initialPreset.renameConfig) }
    var organizeConfig by remember { mutableStateOf(initialPreset.organizeConfig) }
    var moveConfig by remember { mutableStateOf(initialPreset.moveConfig) }
    var exifConfig by remember { mutableStateOf(initialPreset.exifEditConfig) }
    var dateShiftConfig by remember { mutableStateOf(initialPreset.dateShiftConfig) }
    var dateSetConfig by remember { mutableStateOf(initialPreset.dateSetIncrementConfig) }
    var filenameDateConfig by remember { mutableStateOf(initialPreset.filenameDateConfig) }
    var gpxConfig by remember { mutableStateOf(initialPreset.gpxConfig) }
    var thumbConfig by remember { mutableStateOf(initialPreset.thumbnailConfig) }
    var optimizeConfig by remember { mutableStateOf(initialPreset.optimizeConfig) }

    var folderPickerTarget by remember { mutableStateOf<String?>(null) }
    var smbDialogTarget by remember { mutableStateOf<String?>(null) }
    var showAddConditionDialog by remember { mutableStateOf(false) }
    var smbRemotes by remember { mutableStateOf<List<RcloneRemote>>(emptyList()) }

    val gpxPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val dest = File(context.filesDir, "batch_organizer/gpx_import_${System.currentTimeMillis()}.gpx")
                dest.parentFile?.mkdirs()
                context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                gpxConfig = gpxConfig.copy(gpxFilePath = dest.absolutePath)
            }
        }
    }

    LaunchedEffect(sourceType, actionType, smbDialogTarget) {
        if (sourceType == BatchSourceType.SMB_REMOTE || actionType == BatchActionType.MOVE_COPY) {
            RcloneEngine.listRemotes(context).onSuccess { list ->
                smbRemotes = list
            }
        }
    }

    fun buildPreset(): BatchPreset = initialPreset.copy(
        name = name.trim().ifBlank { actionType.label },
        actionType = actionType,
        sourceType = sourceType,
        sourceFolders = sourceFolders,
        smbSourceRemoteName = smbSourceRemoteName.trim(),
        smbSourceRemotePath = smbSourceRemotePath.trim(),
        filter = filter,
        renameConfig = renameConfig,
        organizeConfig = organizeConfig,
        moveConfig = moveConfig,
        exifEditConfig = exifConfig,
        dateShiftConfig = dateShiftConfig,
        dateSetIncrementConfig = dateSetConfig,
        filenameDateConfig = filenameDateConfig,
        gpxConfig = gpxConfig,
        thumbnailConfig = thumbConfig,
        optimizeConfig = optimizeConfig
    )

    PredictiveBackSubScreenContainer(enabled = enableBackHandler, onBack = onDismiss) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = titleOverride ?: "Preset",
                onBack = onDismiss,
                actions = {
                    TextButton(
                        onClick = { onSaveAndPreview(buildPreset()) },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
                    ) {
                        Text("Preview", style = MaterialTheme.typography.labelLarge)
                    }
                    Surface(
                        onClick = { onSave(buildPreset()) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .height(34.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        ) {
                            Text(
                                "Save",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 12.dp,
                    bottom = padding.calculateBottomPadding() + 12.dp
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (isBusy) {
                LinearProgressIndicator(
                    progress = { busyProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            }
            FileToolTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (!lockActionType) {
                // Action Type Picker
                SectionHeader("Action")
                FileToolScrollableChoicePillRow(
                    options = BatchActionType.entries.filter { it != BatchActionType.MANUAL_REVIEW },
                    selectedOption = actionType,
                    labelFor = { it.shortLabel },
                    onSelect = { actionType = it }
                )
            }

            // Source (Local / SD or SMB / NAS)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionHeader("Source")
                if (sourceType == BatchSourceType.LOCAL) {
                    TextButton(onClick = { folderPickerTarget = "source" }) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add folder")
                    }
                } else {
                    TextButton(onClick = { smbDialogTarget = "source" }) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add SMB")
                    }
                }
            }
            FileToolScrollableChoicePillRow(
                options = BatchSourceType.entries,
                selectedOption = sourceType,
                labelFor = { it.label },
                onSelect = { sourceType = it }
            )
            if (sourceType == BatchSourceType.LOCAL) {
                if (sourceFolders.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        sourceFolders.forEach { path ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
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
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = path.removePrefix(defaultRoot).ifBlank { "/" },
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    IconButton(
                                        onClick = { sourceFolders = sourceFolders - path },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (smbRemotes.isNotEmpty()) {
                    FileToolScrollableChoicePillRow(
                        options = smbRemotes,
                        selectedOption = smbRemotes.firstOrNull { it.name == smbSourceRemoteName },
                        labelFor = { it.name },
                        onSelect = { smbSourceRemoteName = it.name }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FileToolTextField(
                        value = smbSourceRemoteName,
                        onValueChange = { smbSourceRemoteName = it },
                        label = { Text("Remote") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    FileToolTextField(
                        value = smbSourceRemotePath,
                        onValueChange = { smbSourceRemotePath = it },
                        label = { Text("Folder") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Action-Specific Configuration
            when (actionType) {
                BatchActionType.RENAME -> {
                    SectionHeader("Rename Format")
                    FileToolTextField(
                        value = renameConfig.formatTemplate,
                        onValueChange = { renameConfig = renameConfig.copy(formatTemplate = it) },
                        label = { Text("Template") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    BatchOutlinedPillRow {
                        BatchOrganizerEngine.AVAILABLE_RENAME_TOKENS.forEach { (token, _) ->
                            BatchChoicePill(label = token, selected = false, onClick = {
                                val cur = renameConfig.formatTemplate
                                val sep = if (cur.isNotEmpty() && !cur.endsWith("_") && !cur.endsWith("-")) "_" else ""
                                renameConfig = renameConfig.copy(formatTemplate = "$cur$sep$token")
                            })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FileToolTextField(
                            value = renameConfig.prefix,
                            onValueChange = { renameConfig = renameConfig.copy(prefix = it) },
                            label = { Text("Prefix") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FileToolTextField(
                            value = renameConfig.suffix,
                            onValueChange = { renameConfig = renameConfig.copy(suffix = it) },
                            label = { Text("Suffix") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FileToolTextField(
                            value = renameConfig.findText,
                            onValueChange = { renameConfig = renameConfig.copy(findText = it) },
                            label = { Text("Find") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FileToolTextField(
                            value = renameConfig.replaceText,
                            onValueChange = { renameConfig = renameConfig.copy(replaceText = it) },
                            label = { Text("Replace") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Regex", selected = renameConfig.useRegex, onClick = { renameConfig = renameConfig.copy(useRegex = !renameConfig.useRegex) })
                        BatchChoicePill(label = "Counter", selected = renameConfig.useCounter, onClick = { renameConfig = renameConfig.copy(useCounter = !renameConfig.useCounter) })
                        BatchChoicePill(label = "Randomize", selected = renameConfig.randomizeLength > 0, onClick = {
                            renameConfig = renameConfig.copy(
                                randomizeLength = if (renameConfig.randomizeLength > 0) 0 else 10
                            )
                        })
                    }
                    if (renameConfig.useCounter) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FileToolTextField(
                                value = renameConfig.counterStart.toString(),
                                onValueChange = { v ->
                                    v.toIntOrNull()?.let { renameConfig = renameConfig.copy(counterStart = it) }
                                },
                                label = { Text("Start") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            FileToolTextField(
                                value = renameConfig.counterPadDigits.toString(),
                                onValueChange = { v ->
                                    v.toIntOrNull()?.let { renameConfig = renameConfig.copy(counterPadDigits = it.coerceIn(1, 8)) }
                                },
                                label = { Text("Digits") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    SectionHeader("Case")
                    FileToolScrollableChoicePillRow(
                        options = RenameCaseTransform.entries,
                        selectedOption = renameConfig.caseTransform,
                        labelFor = { it.label },
                        onSelect = { renameConfig = renameConfig.copy(caseTransform = it) }
                    )
                    CollisionPolicyRow(
                        selected = renameConfig.collisionPolicy,
                        onSelect = { renameConfig = renameConfig.copy(collisionPolicy = it) }
                    )
                }

                BatchActionType.ORGANIZE -> {
                    SectionHeader("Folder Template")
                    FileToolTextField(
                        value = organizeConfig.folderTemplate,
                        onValueChange = { organizeConfig = organizeConfig.copy(folderTemplate = it) },
                        label = { Text("Subfolder pattern") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    BatchOutlinedPillRow {
                        BatchOrganizerEngine.AVAILABLE_FOLDER_TOKENS.forEach { (tpl, _) ->
                            BatchChoicePill(label = tpl, selected = false, onClick = { organizeConfig = organizeConfig.copy(folderTemplate = tpl) })
                        }
                    }
                    FolderSelectField(
                        label = "Destination root (optional)",
                        path = organizeConfig.destinationRoot,
                        onPick = { folderPickerTarget = "organize_dest" },
                        onClear = { organizeConfig = organizeConfig.copy(destinationRoot = "") }
                    )
                    FileToolTextField(
                        value = organizeConfig.missingMetadataFallback,
                        onValueChange = { organizeConfig = organizeConfig.copy(missingMetadataFallback = it) },
                        label = { Text("Fallback folder") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Copy", selected = organizeConfig.copyInsteadOfMove, onClick = { organizeConfig = organizeConfig.copy(copyInsteadOfMove = !organizeConfig.copyInsteadOfMove) })
                        BatchChoicePill(label = "Delete empty folders", selected = organizeConfig.deleteEmptyFolders, onClick = { organizeConfig = organizeConfig.copy(deleteEmptyFolders = !organizeConfig.deleteEmptyFolders) })
                    }
                    CollisionPolicyRow(
                        selected = organizeConfig.collisionPolicy,
                        onSelect = { organizeConfig = organizeConfig.copy(collisionPolicy = it) }
                    )
                }

                BatchActionType.MOVE_COPY -> {
                    SectionHeader("Destination")
                    FileToolScrollableChoicePillRow(
                        options = DestinationStorageType.entries,
                        selectedOption = moveConfig.destinationType,
                        labelFor = { it.label },
                        onSelect = { moveConfig = moveConfig.copy(destinationType = it) }
                    )
                    if (moveConfig.destinationType == DestinationStorageType.LOCAL_OR_SD) {
                        FolderSelectField(
                            label = "Destination folder",
                            path = moveConfig.localDestinationPath,
                            onPick = { folderPickerTarget = "move_dest" },
                            onClear = { moveConfig = moveConfig.copy(localDestinationPath = "") }
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("SMB / Remote", style = MaterialTheme.typography.labelLarge)
                            TextButton(onClick = { smbDialogTarget = "dest" }) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add SMB")
                            }
                        }
                        if (smbRemotes.isNotEmpty()) {
                            FileToolScrollableChoicePillRow(
                                options = smbRemotes,
                                selectedOption = smbRemotes.firstOrNull { it.name == moveConfig.smbRemoteName },
                                labelFor = { "${it.name} (${it.type})" },
                                onSelect = { moveConfig = moveConfig.copy(smbRemoteName = it.name) }
                            )
                        }
                        FileToolTextField(
                            value = moveConfig.smbRemoteName,
                            onValueChange = { moveConfig = moveConfig.copy(smbRemoteName = it) },
                            label = { Text("Remote name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        FileToolTextField(
                            value = moveConfig.smbRemotePath,
                            onValueChange = { moveConfig = moveConfig.copy(smbRemotePath = it) },
                            label = { Text("Remote subfolder") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Copy", selected = moveConfig.copyInsteadOfMove, onClick = { moveConfig = moveConfig.copy(copyInsteadOfMove = !moveConfig.copyInsteadOfMove) })
                        BatchChoicePill(label = "Delete empty folders", selected = moveConfig.deleteEmptyFolders, onClick = { moveConfig = moveConfig.copy(deleteEmptyFolders = !moveConfig.deleteEmptyFolders) })
                    }
                }

                BatchActionType.EXIF_EDIT -> {
                    SectionHeader("EXIF Fields")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FileToolTextField(
                            value = exifConfig.make.orEmpty(),
                            onValueChange = { exifConfig = exifConfig.copy(make = it.ifBlank { null }) },
                            label = { Text("Make") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FileToolTextField(
                            value = exifConfig.model.orEmpty(),
                            onValueChange = { exifConfig = exifConfig.copy(model = it.ifBlank { null }) },
                            label = { Text("Model") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FileToolTextField(
                            value = exifConfig.artist.orEmpty(),
                            onValueChange = { exifConfig = exifConfig.copy(artist = it.ifBlank { null }) },
                            label = { Text("Artist") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FileToolTextField(
                            value = exifConfig.copyright.orEmpty(),
                            onValueChange = { exifConfig = exifConfig.copy(copyright = it.ifBlank { null }) },
                            label = { Text("Copyright") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    FileToolTextField(
                        value = exifConfig.description.orEmpty(),
                        onValueChange = { exifConfig = exifConfig.copy(description = it.ifBlank { null }) },
                        label = { Text("Description") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Strip GPS", selected = exifConfig.clearGps, onClick = { exifConfig = exifConfig.copy(clearGps = !exifConfig.clearGps) })
                        BatchChoicePill(label = "Keep mtime", selected = exifConfig.preserveFileModifiedDate, onClick = { exifConfig = exifConfig.copy(preserveFileModifiedDate = !exifConfig.preserveFileModifiedDate) })
                    }
                }

                BatchActionType.DATE_SHIFT -> {
                    SectionHeader("Time Delta (±)")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SignedIntField("Days", dateShiftConfig.deltaDays, Modifier.weight(1f)) {
                            dateShiftConfig = dateShiftConfig.copy(deltaDays = it)
                        }
                        SignedIntField("Hours", dateShiftConfig.deltaHours, Modifier.weight(1f)) {
                            dateShiftConfig = dateShiftConfig.copy(deltaHours = it)
                        }
                        SignedIntField("Min", dateShiftConfig.deltaMinutes, Modifier.weight(1f)) {
                            dateShiftConfig = dateShiftConfig.copy(deltaMinutes = it)
                        }
                        SignedIntField("Sec", dateShiftConfig.deltaSeconds, Modifier.weight(1f)) {
                            dateShiftConfig = dateShiftConfig.copy(deltaSeconds = it)
                        }
                    }
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Sync file modified date", selected = dateShiftConfig.syncFileModifiedDate, onClick = { dateShiftConfig = dateShiftConfig.copy(syncFileModifiedDate = !dateShiftConfig.syncFileModifiedDate) })
                    }
                }

                BatchActionType.DATE_SET_INCREMENT -> {
                    SectionHeader("Base Date & Increment")
                    var dateText by remember {
                        mutableStateOf(BatchOrganizerEngine.formatDisplayDate(dateSetConfig.baseEpochMillis))
                    }
                    FileToolTextField(
                        value = dateText,
                        onValueChange = { txt ->
                            dateText = txt
                            runCatching {
                                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(txt.trim())?.time
                            }.getOrNull()?.let { ms ->
                                dateSetConfig = dateSetConfig.copy(baseEpochMillis = ms)
                            }
                        },
                        label = { Text("Start (yyyy-MM-dd HH:mm:ss)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SignedIntField("+Hours", dateSetConfig.incrementHours, Modifier.weight(1f)) {
                            dateSetConfig = dateSetConfig.copy(incrementHours = it.coerceAtLeast(0))
                        }
                        SignedIntField("+Min", dateSetConfig.incrementMinutes, Modifier.weight(1f)) {
                            dateSetConfig = dateSetConfig.copy(incrementMinutes = it.coerceAtLeast(0))
                        }
                        SignedIntField("+Sec", dateSetConfig.incrementSeconds, Modifier.weight(1f)) {
                            dateSetConfig = dateSetConfig.copy(incrementSeconds = it.coerceAtLeast(0))
                        }
                    }
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Sync file modified date", selected = dateSetConfig.syncFileModifiedDate, onClick = { dateSetConfig = dateSetConfig.copy(syncFileModifiedDate = !dateSetConfig.syncFileModifiedDate) })
                    }
                }

                BatchActionType.PARSE_DATE_FROM_FILENAME -> {
                    SectionHeader("Filename Date Parsing")
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Write EXIF", selected = filenameDateConfig.writeExifDate, onClick = { filenameDateConfig = filenameDateConfig.copy(writeExifDate = !filenameDateConfig.writeExifDate) })
                        BatchChoicePill(label = "Write mtime", selected = filenameDateConfig.writeFileModifiedDate, onClick = { filenameDateConfig = filenameDateConfig.copy(writeFileModifiedDate = !filenameDateConfig.writeFileModifiedDate) })
                        BatchChoicePill(label = "Only if missing", selected = filenameDateConfig.onlyIfExifMissing, onClick = { filenameDateConfig = filenameDateConfig.copy(onlyIfExifMissing = !filenameDateConfig.onlyIfExifMissing) })
                    }
                    FileToolTextField(
                        value = filenameDateConfig.customRegex,
                        onValueChange = { filenameDateConfig = filenameDateConfig.copy(customRegex = it) },
                        label = { Text("Custom regex (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FileToolTextField(
                        value = filenameDateConfig.customDateFormat,
                        onValueChange = { filenameDateConfig = filenameDateConfig.copy(customDateFormat = it) },
                        label = { Text("Custom format (e.g. yyyyMMdd_HHmmss)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                BatchActionType.FIX_FILE_MODIFIED_DATE -> Unit

                BatchActionType.GPX_GEOTAG -> {
                    SectionHeader("GPX Track")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FileToolTextField(
                            value = gpxConfig.gpxFilePath.substringAfterLast('/'),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(".gpx file") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = { gpxPickerLauncher.launch(arrayOf("*/*")) },
                            shape = CircleShape
                        ) {
                            Text("Pick GPX")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SignedIntField("Max gap (min)", (gpxConfig.maxTimeGapSeconds / 60L).toInt(), Modifier.weight(1f)) {
                            gpxConfig = gpxConfig.copy(maxTimeGapSeconds = it.coerceAtLeast(1) * 60L)
                        }
                        SignedIntField("TZ offset (min)", (gpxConfig.cameraTimezoneOffsetSeconds / 60L).toInt(), Modifier.weight(1f)) {
                            gpxConfig = gpxConfig.copy(cameraTimezoneOffsetSeconds = it * 60L)
                        }
                    }
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Interpolate", selected = gpxConfig.interpolateTrackpoints, onClick = { gpxConfig = gpxConfig.copy(interpolateTrackpoints = !gpxConfig.interpolateTrackpoints) })
                        BatchChoicePill(label = "Overwrite GPS", selected = gpxConfig.overwriteExistingGps, onClick = { gpxConfig = gpxConfig.copy(overwriteExistingGps = !gpxConfig.overwriteExistingGps) })
                    }
                }

                BatchActionType.ADD_EXIF_THUMBNAILS -> {
                    SectionHeader("EXIF Thumbnail")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SignedIntField("Max px", thumbConfig.maxDimensionPx, Modifier.weight(1f)) {
                            thumbConfig = thumbConfig.copy(maxDimensionPx = it.coerceIn(96, 512))
                        }
                        SignedIntField("Quality", thumbConfig.jpegQuality, Modifier.weight(1f)) {
                            thumbConfig = thumbConfig.copy(jpegQuality = it.coerceIn(50, 95))
                        }
                    }
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Only missing thumbnails", selected = thumbConfig.onlyWhenMissing, onClick = { thumbConfig = thumbConfig.copy(onlyWhenMissing = !thumbConfig.onlyWhenMissing) })
                    }
                }

                BatchActionType.OPTIMIZE_IMAGES -> {
                    SectionHeader("Resize & Compress")
                    FileToolScrollableChoicePillRow(
                        options = OptimizeOutputFormat.entries,
                        selectedOption = optimizeConfig.format,
                        labelFor = { it.label },
                        onSelect = { optimizeConfig = optimizeConfig.copy(format = it) }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SignedIntField("Max W", optimizeConfig.maxWidthPx, Modifier.weight(1f)) {
                            optimizeConfig = optimizeConfig.copy(maxWidthPx = it.coerceIn(256, 8192))
                        }
                        SignedIntField("Max H", optimizeConfig.maxHeightPx, Modifier.weight(1f)) {
                            optimizeConfig = optimizeConfig.copy(maxHeightPx = it.coerceIn(256, 8192))
                        }
                        SignedIntField("Quality", optimizeConfig.quality, Modifier.weight(1f)) {
                            optimizeConfig = optimizeConfig.copy(quality = it.coerceIn(10, 100))
                        }
                    }
                    BatchOutlinedPillRow {
                        BatchChoicePill(label = "Keep EXIF", selected = optimizeConfig.preserveExif, onClick = { optimizeConfig = optimizeConfig.copy(preserveExif = !optimizeConfig.preserveExif) })
                        BatchChoicePill(label = "Replace original", selected = optimizeConfig.replaceOriginal, onClick = { optimizeConfig = optimizeConfig.copy(replaceOriginal = !optimizeConfig.replaceOriginal) })
                        BatchChoicePill(label = "Skip if larger", selected = optimizeConfig.skipIfOutputLarger, onClick = { optimizeConfig = optimizeConfig.copy(skipIfOutputLarger = !optimizeConfig.skipIfOutputLarger) })
                    }
                }

                BatchActionType.MANUAL_REVIEW -> Unit
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Filters & EXIF Conditions
            SectionHeader("Filters & Conditions")
            FileToolScrollableChoicePillRow(
                options = BatchMediaScope.entries,
                selectedOption = filter.mediaScope,
                labelFor = { it.label },
                onSelect = { filter = filter.copy(mediaScope = it) }
            )
            BatchOutlinedPillRow {
                BatchChoicePill(label = "Subfolders", selected = filter.recursive, onClick = { filter = filter.copy(recursive = !filter.recursive) })
                BatchChoicePill(label = "Hidden", selected = filter.includeHidden, onClick = { filter = filter.copy(includeHidden = !filter.includeHidden) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FileToolTextField(
                    value = filter.includeKeywords.joinToString(", "),
                    onValueChange = { txt ->
                        filter = filter.copy(includeKeywords = txt.split(",").map { it.trim() }.filter { it.isNotEmpty() })
                    },
                    label = { Text("Include keywords") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                FileToolTextField(
                    value = filter.excludeKeywords.joinToString(", "),
                    onValueChange = { txt ->
                        filter = filter.copy(excludeKeywords = txt.split(",").map { it.trim() }.filter { it.isNotEmpty() })
                    },
                    label = { Text("Exclude keywords") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            // EXIF Conditions list
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("EXIF Conditions (${filter.exifConditions.size})", style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = { showAddConditionDialog = true }) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add")
                }
            }
            filter.exifConditions.forEachIndexed { idx, cond ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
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
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${cond.field.label} ${cond.operator.label} ${cond.value}".trim(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                filter = filter.copy(
                                    exifConditions = filter.exifConditions.filterIndexed { i, _ -> i != idx }
                                )
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
    }

    if (folderPickerTarget != null) {
        FolderPickerDialog(
            initialPath = defaultRoot,
            title = "Select folder",
            onSelect = { chosen ->
                when (folderPickerTarget) {
                    "source" -> if (chosen !in sourceFolders) sourceFolders = sourceFolders + chosen
                    "organize_dest" -> organizeConfig = organizeConfig.copy(destinationRoot = chosen)
                    "move_dest" -> moveConfig = moveConfig.copy(localDestinationPath = chosen)
                }
                folderPickerTarget = null
            },
            onDismiss = { folderPickerTarget = null }
        )
    }

    if (showAddConditionDialog) {
        ExifConditionDialog(
            onAdd = { cond ->
                filter = filter.copy(exifConditions = filter.exifConditions + cond)
                showAddConditionDialog = false
            },
            onDismiss = { showAddConditionDialog = false }
        )
    }

    if (smbDialogTarget != null) {
        val target = smbDialogTarget
        AddSmbRemoteDialog(
            onCreate = { remoteName, host, user, pass, share ->
                scope.launch {
                    val params = buildMap {
                        put("host", host)
                        if (user.isNotBlank()) put("user", user)
                        if (pass.isNotBlank()) put("pass", pass)
                    }
                    RcloneEngine.createRemote(context, remoteName, "smb", params)
                    if (target == "source") {
                        smbSourceRemoteName = remoteName
                        smbSourceRemotePath = share
                    } else {
                        moveConfig = moveConfig.copy(
                            smbRemoteName = remoteName,
                            smbRemotePath = share
                        )
                    }
                    smbDialogTarget = null
                }
            },
            onDismiss = { smbDialogTarget = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatchPreviewDialog(
    title: String,
    items: List<BatchPreviewItem>,
    onConfirmRun: () -> Unit,
    onDismiss: () -> Unit
) {
    val changedCount = remember(items) { items.count { it.willChange } }
    val conflictCount = remember(items) { items.count { it.hasConflict } }

    PredictiveBackSubScreenContainer(enabled = true, onBack = onDismiss) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = title,
                subtitle = "$changedCount changes · ${items.size} scanned" +
                    if (conflictCount > 0) " · $conflictCount skipped" else "",
                onBack = onDismiss,
                actions = {
                    Surface(
                        onClick = onConfirmRun,
                        enabled = changedCount > 0,
                        shape = CircleShape,
                        color = if (changedCount > 0) {
                            MaterialTheme.colorScheme.inverseSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        contentColor = if (changedCount > 0) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .height(34.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                "Run",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text("No matching files", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val listState = rememberLazyListState()
            val previewSections = remember(items) {
                buildAlphaFastScrollSections(items) { it.sourceName }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(items, key = { it.sourcePath }) { item ->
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
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ToolMediaThumbnail(
                                    path = item.sourcePath,
                                    contentDescription = item.sourceName,
                                    size = 48.dp
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = item.sourceName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = "→ ${item.targetName}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (item.willChange) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (item.hasConflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                    Text(
                                        text = item.warning ?: item.actionSummary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (item.hasConflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                HomeFastScrollbar(
                    listState = listState,
                    topContentPadding = 8.dp,
                    bottomContentPadding = 24.dp,
                    thumbColor = MaterialTheme.colorScheme.primary,
                    previewSections = previewSections
                )
            }
        }
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManualReviewDialog(
    initialItems: List<BatchPreviewItem>,
    onApply: (List<BatchPreviewItem>) -> Unit,
    onDismiss: () -> Unit
) {
    var editableItems by remember(initialItems) { mutableStateOf(initialItems) }
    val pendingChanges = remember(editableItems) {
        editableItems.count { it.markedForDelete || (it.targetName.isNotBlank() && it.targetName != it.sourceName) }
    }

    PredictiveBackSubScreenContainer(enabled = true, onBack = onDismiss) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = "Manual Review",
                onBack = onDismiss,
                actions = {
                    Surface(
                        onClick = { onApply(editableItems) },
                        enabled = pendingChanges > 0,
                        shape = CircleShape,
                        color = if (pendingChanges > 0) {
                            MaterialTheme.colorScheme.inverseSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        contentColor = if (pendingChanges > 0) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .height(34.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            Text(
                                "Apply ($pendingChanges)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        val listState = rememberLazyListState()
        val reviewSections = remember(editableItems) {
            buildAlphaFastScrollSections(editableItems) { it.sourceName }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            itemsIndexed(editableItems, key = { _, it -> it.sourcePath }) { idx, item ->
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (item.markedForDelete) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 2.dp,
                    shadowElevation = 3.5.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ToolMediaThumbnail(
                            path = item.sourcePath,
                            contentDescription = item.sourceName,
                            size = 48.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            FileToolTextField(
                                value = item.targetName,
                                onValueChange = { updated ->
                                    editableItems = editableItems.toMutableList().also { list ->
                                        list[idx] = item.copy(targetName = updated)
                                    }
                                },
                                enabled = !item.markedForDelete,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(
                                    textDecoration = if (item.markedForDelete) TextDecoration.LineThrough else TextDecoration.None
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        IconButton(
                            onClick = {
                                editableItems = editableItems.toMutableList().also { list ->
                                    list[idx] = item.copy(markedForDelete = !item.markedForDelete)
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (item.markedForDelete) Icons.Outlined.DeleteForever else Icons.Outlined.Delete,
                                contentDescription = "Delete",
                                tint = if (item.markedForDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        HomeFastScrollbar(
            listState = listState,
            topContentPadding = 8.dp,
            bottomContentPadding = 24.dp,
            thumbColor = MaterialTheme.colorScheme.primary,
            previewSections = reviewSections
        )
        }
    }
    }
}

private val TOOL_THUMB_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp", "avif", "dng", "arw", "cr2", "cr3", "nef", "raf", "orf", "rw2")
private val TOOL_THUMB_VIDEO_EXTS = setOf("mp4", "mkv", "mov", "webm", "3gp", "avi", "m4v", "ts", "mts")

internal fun <T> buildAlphaFastScrollSections(items: List<T>, nameSelector: (T) -> String): List<FastScrollSection> {
    if (items.isEmpty()) return emptyList()
    val result = ArrayList<FastScrollSection>()
    var lastLabel: String? = null
    items.forEachIndexed { idx, item ->
        val raw = nameSelector(item).trim()
        val ch = raw.firstOrNull()?.uppercaseChar()
        val label = when {
            ch == null -> "#"
            ch.isLetter() -> ch.toString()
            else -> "#"
        }
        if (label != lastLabel) {
            result += FastScrollSection(itemIndex = idx, label = label)
            lastLabel = label
        }
    }
    return result
}

@Composable
internal fun ToolMediaThumbnail(
    path: String,
    contentDescription: String?,
    size: androidx.compose.ui.unit.Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val ext = remember(path) { path.substringAfterLast('.', "").lowercase(Locale.ROOT) }
    val isImage = ext in TOOL_THUMB_IMAGE_EXTS
    val isVideo = ext in TOOL_THUMB_VIDEO_EXTS
    val isZip = ext == "zip"
    val fileExists = remember(path) { path.isNotBlank() && File(path).isFile }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.size(size)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            if (fileExists && (isImage || isVideo)) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(File(path))
                        .size(128)
                        .precision(Precision.INEXACT)
                        .memoryCacheKey("tool_thumb:$path:128")
                        .diskCacheKey("tool_thumb:$path:128")
                        .allowRgb565(true)
                        .allowHardware(true)
                        .crossfade(false)
                        .build(),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (isVideo) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f),
                        modifier = Modifier.size(20.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            } else {
                Icon(
                    imageVector = if (isZip) Icons.Outlined.Archive else Icons.Outlined.Description,
                    contentDescription = contentDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkflowEditorDialog(
    initialWorkflow: BatchWorkflow,
    availablePresets: List<BatchPreset>,
    onSave: (BatchWorkflow) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(initialWorkflow.name) }
    var presetIds by remember { mutableStateOf(initialWorkflow.presetIds) }
    var schedule by remember { mutableStateOf(initialWorkflow.schedule) }
    var enabled by remember { mutableStateOf(initialWorkflow.enabled) }

    PredictiveBackSubScreenContainer(enabled = true, onBack = onDismiss) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = "Workflow",
                onBack = onDismiss,
                actions = {
                    Surface(
                        onClick = {
                            onSave(
                                initialWorkflow.copy(
                                    name = name.trim().ifBlank { "Workflow" },
                                    presetIds = presetIds,
                                    schedule = schedule,
                                    enabled = enabled
                                )
                            )
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .height(34.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        ) {
                            Text(
                                "Save",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding() + 12.dp,
                    bottom = padding.calculateBottomPadding() + 12.dp
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            FileToolTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Workflow name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            SectionHeader("Steps (${presetIds.size})")
            presetIds.forEachIndexed { idx, pid ->
                val preset = availablePresets.firstOrNull { it.id == pid }
                Surface(
                    shape = RoundedCornerShape(16.dp),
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
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${idx + 1}. ${preset?.name ?: "Missing preset"}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).basicMarquee(iterations = Int.MAX_VALUE),
                            maxLines = 1,
                            softWrap = false
                        )
                        if (idx > 0) {
                            IconButton(
                                onClick = {
                                    val m = presetIds.toMutableList()
                                    val tmp = m[idx - 1]; m[idx - 1] = m[idx]; m[idx] = tmp
                                    presetIds = m
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Up", modifier = Modifier.size(18.dp))
                            }
                        }
                        if (idx < presetIds.lastIndex) {
                            IconButton(
                                onClick = {
                                    val m = presetIds.toMutableList()
                                    val tmp = m[idx + 1]; m[idx + 1] = m[idx]; m[idx] = tmp
                                    presetIds = m
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Down", modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(
                            onClick = { presetIds = presetIds.filterIndexed { i, _ -> i != idx } },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            SectionHeader("Add Preset Step")
            BatchOutlinedPillRow {
                availablePresets.forEach { preset ->
                    BatchChoicePill(label = "+ ${preset.name}", selected = false, onClick = { presetIds = presetIds + preset.id })
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            SectionHeader("Schedule")
            FileToolScrollableChoicePillRow(
                options = WorkflowScheduleMode.entries,
                selectedOption = schedule.mode,
                labelFor = { it.label },
                onSelect = { schedule = schedule.copy(mode = it) }
            )

            when (schedule.mode) {
                WorkflowScheduleMode.INTERVAL -> {
                    val intervals = listOf(1, 6, 12, 24, 72, 168)
                    FileToolScrollableChoicePillRow(
                        options = intervals,
                        selectedOption = schedule.intervalHours,
                        labelFor = { hrs -> if (hrs >= 24) "${hrs / 24}d" else "${hrs}h" },
                        onSelect = { hrs -> schedule = schedule.copy(intervalHours = hrs) }
                    )
                }
                WorkflowScheduleMode.WEEKLY -> {
                    val dayLabels = listOf(1 to "S", 2 to "M", 3 to "T", 4 to "W", 5 to "T", 6 to "F", 7 to "S")
                    BatchOutlinedPillRow {
                        dayLabels.forEach { (dow, lbl) ->
                            val active = dow in schedule.daysOfWeek
                            BatchChoicePill(label = lbl, selected = active, onClick = {
                                val next = if (active) schedule.daysOfWeek - dow else schedule.daysOfWeek + dow
                                schedule = schedule.copy(daysOfWeek = next)
                            })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SignedIntField("Hour (0–23)", schedule.hourOfDay, Modifier.weight(1f)) {
                            schedule = schedule.copy(hourOfDay = it.coerceIn(0, 23))
                        }
                        SignedIntField("Minute", schedule.minute, Modifier.weight(1f)) {
                            schedule = schedule.copy(minute = it.coerceIn(0, 59))
                        }
                    }
                }
                WorkflowScheduleMode.MANUAL -> Unit
            }

            if (schedule.mode != WorkflowScheduleMode.MANUAL) {
                BatchOutlinedPillRow {
                    BatchChoicePill(label = "Wi-Fi only", selected = schedule.requireWifi, onClick = { schedule = schedule.copy(requireWifi = !schedule.requireWifi) })
                    BatchChoicePill(label = "While charging", selected = schedule.requireCharging, onClick = { schedule = schedule.copy(requireCharging = !schedule.requireCharging) })
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
    }
}

@Composable
internal fun WatcherEditorDialog(
    initialRule: FolderAutomationRule,
    presets: List<BatchPreset>,
    workflows: List<BatchWorkflow>,
    onSave: (FolderAutomationRule) -> Unit,
    onDismiss: () -> Unit
) {
    val defaultRoot = remember { Environment.getExternalStorageDirectory().absolutePath }
    var name by remember { mutableStateOf(initialRule.name) }
    var folder by remember { mutableStateOf(initialRule.watchFolderPath) }
    var presetId by remember { mutableStateOf(initialRule.presetId) }
    var workflowId by remember { mutableStateOf(initialRule.workflowId) }
    var settleSeconds by remember { mutableStateOf(initialRule.settleDelaySeconds) }
    var includeSubfolders by remember { mutableStateOf(initialRule.includeSubfolders) }
    var showFolderPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Folder Automation") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FileToolTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Rule name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FolderSelectField(
                    label = "Watch folder",
                    path = folder,
                    onPick = { showFolderPicker = true },
                    onClear = { folder = "" }
                )
                Text("Run Preset", style = MaterialTheme.typography.labelLarge)
                if (presets.isNotEmpty()) {
                    FileToolScrollableChoicePillRow(
                        options = presets,
                        selectedOption = presets.firstOrNull { it.id == presetId },
                        labelFor = { it.name },
                        onSelect = { presetId = it.id; workflowId = null }
                    )
                }
                if (workflows.isNotEmpty()) {
                    Text("Or Run Workflow", style = MaterialTheme.typography.labelLarge)
                    FileToolScrollableChoicePillRow(
                        options = workflows,
                        selectedOption = workflows.firstOrNull { it.id == workflowId },
                        labelFor = { it.name },
                        onSelect = { workflowId = it.id; presetId = null }
                    )
                }
                SignedIntField("Settle delay (sec)", settleSeconds, Modifier.fillMaxWidth()) {
                    settleSeconds = it.coerceIn(1, 60)
                }
                BatchOutlinedPillRow {
                    BatchChoicePill(label = "Include subfolders", selected = includeSubfolders, onClick = { includeSubfolders = !includeSubfolders })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initialRule.copy(
                            name = name.trim().ifBlank { folder.substringAfterLast('/').ifBlank { "Watcher" } },
                            watchFolderPath = folder,
                            presetId = presetId,
                            workflowId = workflowId,
                            settleDelaySeconds = settleSeconds,
                            includeSubfolders = includeSubfolders
                        )
                    )
                },
                enabled = folder.isNotBlank() && (presetId != null || workflowId != null),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )

    if (showFolderPicker) {
        FolderPickerDialog(
            initialPath = folder.ifBlank { defaultRoot },
            title = "Select watch folder",
            onSelect = { folder = it; showFolderPicker = false },
            onDismiss = { showFolderPicker = false }
        )
    }
}

@Composable
internal fun TaskerIntegrationDialog(
    presets: List<BatchPreset>,
    workflows: List<BatchWorkflow>,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        onCopy("Copied $label")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Tasker Integration") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CopyableCodeRow(
                    label = "Run Preset Action",
                    value = BatchOrganizerTaskerReceiver.ACTION_RUN_PRESET,
                    onCopy = { copyText("Preset Action", it) }
                )
                CopyableCodeRow(
                    label = "Preset Extra",
                    value = "preset_name:${presets.firstOrNull()?.name ?: "My Preset"}",
                    onCopy = { copyText("Preset Extra", it) }
                )
                CopyableCodeRow(
                    label = "Run Workflow Action",
                    value = BatchOrganizerTaskerReceiver.ACTION_RUN_WORKFLOW,
                    onCopy = { copyText("Workflow Action", it) }
                )
                if (workflows.isNotEmpty()) {
                    CopyableCodeRow(
                        label = "Workflow Extra",
                        value = "workflow_name:${workflows.first().name}",
                        onCopy = { copyText("Workflow Extra", it) }
                    )
                }
                CopyableCodeRow(
                    label = "Finished Broadcast",
                    value = BatchOrganizerEngine.ACTION_FINISHED,
                    onCopy = { copyText("Finished Broadcast", it) }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        }
    )
}

@Composable
private fun CopyableCodeRow(label: String, value: String, onCopy: (String) -> Unit) {
    Surface(
        onClick = { onCopy(value) },
        shape = RoundedCornerShape(16.dp),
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
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ExifConditionDialog(
    onAdd: (ExifCondition) -> Unit,
    onDismiss: () -> Unit
) {
    var field by remember { mutableStateOf(ExifField.MODEL) }
    var op by remember { mutableStateOf(ExifConditionOperator.CONTAINS) }
    var value by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("EXIF Condition") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FileToolScrollableChoicePillRow(
                    options = ExifField.entries,
                    selectedOption = field,
                    labelFor = { it.label },
                    onSelect = { field = it }
                )
                FileToolScrollableChoicePillRow(
                    options = ExifConditionOperator.entries,
                    selectedOption = op,
                    labelFor = { it.label },
                    onSelect = { op = it }
                )
                if (op != ExifConditionOperator.EXISTS && op != ExifConditionOperator.MISSING) {
                    FileToolTextField(
                        value = value,
                        onValueChange = { value = it },
                        label = { Text("Value") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onAdd(ExifCondition(field, op, value.trim())) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun AddSmbRemoteDialog(
    onCreate: (name: String, host: String, user: String, pass: String, share: String) -> Unit,
    onDismiss: () -> Unit
) {
    var remoteName by remember { mutableStateOf("nas_smb") }
    var host by remember { mutableStateOf("") }
    var share by remember { mutableStateOf("Photos") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Add SMB / NAS") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FileToolTextField(value = remoteName, onValueChange = { remoteName = it }, label = { Text("Name") }, singleLine = true)
                FileToolTextField(value = host, onValueChange = { host = it }, label = { Text("Host / IP") }, singleLine = true)
                FileToolTextField(value = share, onValueChange = { share = it }, label = { Text("Share / Path") }, singleLine = true)
                FileToolTextField(value = user, onValueChange = { user = it }, label = { Text("Username") }, singleLine = true)
                FileToolTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(remoteName.trim(), host.trim(), user.trim(), pass, share.trim()) },
                enabled = remoteName.isNotBlank() && host.isNotBlank(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun CollisionPolicyRow(
    selected: CollisionPolicy,
    onSelect: (CollisionPolicy) -> Unit
) {
    FileToolScrollableChoicePillRow(
        options = CollisionPolicy.entries,
        selectedOption = selected,
        labelFor = { it.label },
        onSelect = onSelect
    )
}

@Composable
private fun FolderSelectField(
    label: String,
    path: String,
    onPick: () -> Unit,
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FileToolTextField(
            value = path,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            singleLine = true,
            trailingIcon = {
                if (path.isNotEmpty()) {
                    IconButton(onClick = onClear) {
                        Icon(Icons.Outlined.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                    }
                }
            },
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onPick) {
            Icon(Icons.Outlined.FolderOpen, contentDescription = "Pick folder")
        }
    }
}

@Composable
private fun SignedIntField(
    label: String,
    value: Int,
    modifier: Modifier = Modifier,
    onValueChange: (Int) -> Unit
) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    FileToolTextField(
        value = text,
        onValueChange = { raw ->
            text = raw
            raw.toIntOrNull()?.let(onValueChange)
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier
    )
}

@Composable
internal fun BatchOutlinedPillRow(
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
internal fun BatchChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxHeight()
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
internal fun FileToolTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    singleLine: Boolean = true,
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
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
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
