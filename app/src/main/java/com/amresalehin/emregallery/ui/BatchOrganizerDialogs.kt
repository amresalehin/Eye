package com.amresalehin.emregallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.amresalehin.emregallery.batchorganizer.*
import com.amresalehin.emregallery.rclone.RcloneEngine
import com.amresalehin.emregallery.rclone.RcloneRemote
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BatchPresetEditorDialog(
    initialPreset: BatchPreset,
    onSave: (BatchPreset) -> Unit,
    onSaveAndPreview: (BatchPreset) -> Unit,
    onDismiss: () -> Unit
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text("Preset", fontWeight = FontWeight.SemiBold) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close")
                        }
                    },
                    actions = {
                        TextButton(onClick = { onSaveAndPreview(buildPreset()) }) {
                            Text("Preview")
                        }
                        FilledTonalButton(
                            onClick = { onSave(buildPreset()) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                        ) {
                            Text("Save")
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Action Type Picker
                SectionHeader("Action")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BatchActionType.entries.filter { it != BatchActionType.MANUAL_REVIEW }.forEach { type ->
                        BatchChoicePill(label = type.shortLabel, selected = actionType == type, onClick = { actionType = type })
                    }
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
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add folder")
                        }
                    } else {
                        TextButton(onClick = { smbDialogTarget = "source" }) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add SMB")
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BatchSourceType.entries.forEach { st ->
                        BatchChoicePill(
                            label = st.label,
                            selected = sourceType == st,
                            onClick = { sourceType = st }
                        )
                    }
                }
                if (sourceType == BatchSourceType.LOCAL) {
                    if (sourceFolders.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            sourceFolders.forEach { path ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = path.removePrefix(defaultRoot).ifBlank { "/" },
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { sourceFolders = sourceFolders - path },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (smbRemotes.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            smbRemotes.forEach { remote ->
                                BatchChoicePill(
                                    label = remote.name,
                                    selected = smbSourceRemoteName == remote.name,
                                    onClick = { smbSourceRemoteName = remote.name }
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = smbSourceRemoteName,
                            onValueChange = { smbSourceRemoteName = it },
                            label = { Text("Remote") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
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
                        OutlinedTextField(
                            value = renameConfig.formatTemplate,
                            onValueChange = { renameConfig = renameConfig.copy(formatTemplate = it) },
                            label = { Text("Template") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BatchOrganizerEngine.AVAILABLE_RENAME_TOKENS.forEach { (token, _) ->
                                BatchChoicePill(label = token, selected = false, onClick = {
                                        val cur = renameConfig.formatTemplate
                                        val sep = if (cur.isNotEmpty() && !cur.endsWith("_") && !cur.endsWith("-")) "_" else ""
                                        renameConfig = renameConfig.copy(formatTemplate = "$cur$sep$token")
                                    })
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = renameConfig.prefix,
                                onValueChange = { renameConfig = renameConfig.copy(prefix = it) },
                                label = { Text("Prefix") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = renameConfig.suffix,
                                onValueChange = { renameConfig = renameConfig.copy(suffix = it) },
                                label = { Text("Suffix") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = renameConfig.findText,
                                onValueChange = { renameConfig = renameConfig.copy(findText = it) },
                                label = { Text("Find") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = renameConfig.replaceText,
                                onValueChange = { renameConfig = renameConfig.copy(replaceText = it) },
                                label = { Text("Replace") },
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
                                OutlinedTextField(
                                    value = renameConfig.counterStart.toString(),
                                    onValueChange = { v ->
                                        v.toIntOrNull()?.let { renameConfig = renameConfig.copy(counterStart = it) }
                                    },
                                    label = { Text("Start") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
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
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            RenameCaseTransform.entries.forEach { tr ->
                                BatchChoicePill(label = tr.label, selected = renameConfig.caseTransform == tr, onClick = { renameConfig = renameConfig.copy(caseTransform = tr) })
                            }
                        }
                        CollisionPolicyRow(
                            selected = renameConfig.collisionPolicy,
                            onSelect = { renameConfig = renameConfig.copy(collisionPolicy = it) }
                        )
                    }

                    BatchActionType.ORGANIZE -> {
                        SectionHeader("Folder Template")
                        OutlinedTextField(
                            value = organizeConfig.folderTemplate,
                            onValueChange = { organizeConfig = organizeConfig.copy(folderTemplate = it) },
                            label = { Text("Subfolder pattern") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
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
                        OutlinedTextField(
                            value = organizeConfig.missingMetadataFallback,
                            onValueChange = { organizeConfig = organizeConfig.copy(missingMetadataFallback = it) },
                            label = { Text("Fallback folder") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DestinationStorageType.entries.forEach { st ->
                                BatchChoicePill(label = st.label, selected = moveConfig.destinationType == st, onClick = { moveConfig = moveConfig.copy(destinationType = st) })
                            }
                        }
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
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Add SMB")
                                }
                            }
                            if (smbRemotes.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    smbRemotes.forEach { remote ->
                                        BatchChoicePill(label = "${remote.name} (${remote.type})", selected = moveConfig.smbRemoteName == remote.name, onClick = { moveConfig = moveConfig.copy(smbRemoteName = remote.name) })
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = moveConfig.smbRemoteName,
                                onValueChange = { moveConfig = moveConfig.copy(smbRemoteName = it) },
                                label = { Text("Remote name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = moveConfig.smbRemotePath,
                                onValueChange = { moveConfig = moveConfig.copy(smbRemotePath = it) },
                                label = { Text("Remote subfolder") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            BatchChoicePill(label = "Copy", selected = moveConfig.copyInsteadOfMove, onClick = { moveConfig = moveConfig.copy(copyInsteadOfMove = !moveConfig.copyInsteadOfMove) })
                            BatchChoicePill(label = "Delete empty folders", selected = moveConfig.deleteEmptyFolders, onClick = { moveConfig = moveConfig.copy(deleteEmptyFolders = !moveConfig.deleteEmptyFolders) })
                        }
                    }

                    BatchActionType.EXIF_EDIT -> {
                        SectionHeader("EXIF Fields")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = exifConfig.make.orEmpty(),
                                onValueChange = { exifConfig = exifConfig.copy(make = it.ifBlank { null }) },
                                label = { Text("Make") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = exifConfig.model.orEmpty(),
                                onValueChange = { exifConfig = exifConfig.copy(model = it.ifBlank { null }) },
                                label = { Text("Model") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = exifConfig.artist.orEmpty(),
                                onValueChange = { exifConfig = exifConfig.copy(artist = it.ifBlank { null }) },
                                label = { Text("Artist") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = exifConfig.copyright.orEmpty(),
                                onValueChange = { exifConfig = exifConfig.copy(copyright = it.ifBlank { null }) },
                                label = { Text("Copyright") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedTextField(
                            value = exifConfig.description.orEmpty(),
                            onValueChange = { exifConfig = exifConfig.copy(description = it.ifBlank { null }) },
                            label = { Text("Description") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        BatchChoicePill(label = "Sync file modified date", selected = dateShiftConfig.syncFileModifiedDate, onClick = { dateShiftConfig = dateShiftConfig.copy(syncFileModifiedDate = !dateShiftConfig.syncFileModifiedDate) })
                    }

                    BatchActionType.DATE_SET_INCREMENT -> {
                        SectionHeader("Base Date & Increment")
                        var dateText by remember {
                            mutableStateOf(BatchOrganizerEngine.formatDisplayDate(dateSetConfig.baseEpochMillis))
                        }
                        OutlinedTextField(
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
                        BatchChoicePill(label = "Sync file modified date", selected = dateSetConfig.syncFileModifiedDate, onClick = { dateSetConfig = dateSetConfig.copy(syncFileModifiedDate = !dateSetConfig.syncFileModifiedDate) })
                    }

                    BatchActionType.PARSE_DATE_FROM_FILENAME -> {
                        SectionHeader("Filename Date Parsing")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BatchChoicePill(label = "Write EXIF", selected = filenameDateConfig.writeExifDate, onClick = { filenameDateConfig = filenameDateConfig.copy(writeExifDate = !filenameDateConfig.writeExifDate) })
                            BatchChoicePill(label = "Write mtime", selected = filenameDateConfig.writeFileModifiedDate, onClick = { filenameDateConfig = filenameDateConfig.copy(writeFileModifiedDate = !filenameDateConfig.writeFileModifiedDate) })
                            BatchChoicePill(label = "Only if missing", selected = filenameDateConfig.onlyIfExifMissing, onClick = { filenameDateConfig = filenameDateConfig.copy(onlyIfExifMissing = !filenameDateConfig.onlyIfExifMissing) })
                        }
                        OutlinedTextField(
                            value = filenameDateConfig.customRegex,
                            onValueChange = { filenameDateConfig = filenameDateConfig.copy(customRegex = it) },
                            label = { Text("Custom regex (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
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
                            OutlinedTextField(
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        BatchChoicePill(label = "Only missing thumbnails", selected = thumbConfig.onlyWhenMissing, onClick = { thumbConfig = thumbConfig.copy(onlyWhenMissing = !thumbConfig.onlyWhenMissing) })
                    }

                    BatchActionType.OPTIMIZE_IMAGES -> {
                        SectionHeader("Resize & Compress")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OptimizeOutputFormat.entries.forEach { fmt ->
                                BatchChoicePill(label = fmt.label, selected = optimizeConfig.format == fmt, onClick = { optimizeConfig = optimizeConfig.copy(format = fmt) })
                            }
                        }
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
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BatchMediaScope.entries.forEach { sc ->
                        BatchChoicePill(label = sc.label, selected = filter.mediaScope == sc, onClick = { filter = filter.copy(mediaScope = sc) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BatchChoicePill(label = "Subfolders", selected = filter.recursive, onClick = { filter = filter.copy(recursive = !filter.recursive) })
                    BatchChoicePill(label = "Hidden", selected = filter.includeHidden, onClick = { filter = filter.copy(includeHidden = !filter.includeHidden) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = filter.includeKeywords.joinToString(", "),
                        onValueChange = { txt ->
                            filter = filter.copy(includeKeywords = txt.split(",").map { it.trim() }.filter { it.isNotEmpty() })
                        },
                        label = { Text("Include keywords") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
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
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add")
                    }
                }
                filter.exifConditions.forEachIndexed { idx, cond ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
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
                                Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(32.dp))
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "$changedCount changes · ${items.size} scanned" +
                                    if (conflictCount > 0) " · $conflictCount skipped" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close")
                        }
                    },
                    actions = {
                        FilledTonalButton(
                            onClick = onConfirmRun,
                            enabled = changedCount > 0,
                            shape = CircleShape
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Run")
                        }
                        Spacer(Modifier.width(8.dp))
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
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items, key = { it.sourcePath }) { item ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = item.sourceName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "→ ${item.targetName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (item.willChange) FontWeight.Medium else FontWeight.Normal,
                                    color = if (item.hasConflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text("Manual Rename & Delete") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close")
                        }
                    },
                    actions = {
                        FilledTonalButton(
                            onClick = { onApply(editableItems) },
                            enabled = pendingChanges > 0,
                            shape = CircleShape
                        ) {
                            Text("Apply ($pendingChanges)")
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                )
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(editableItems, key = { _, it -> it.sourcePath }) { idx, item ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (item.markedForDelete) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AsyncImage(
                                model = File(item.sourcePath),
                                contentDescription = item.sourceName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                OutlinedTextField(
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
                                    imageVector = if (item.markedForDelete) Icons.Default.Delete else Icons.Outlined.Delete,
                                    contentDescription = "Delete",
                                    tint = if (item.markedForDelete) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text("Workflow") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close")
                        }
                    },
                    actions = {
                        FilledTonalButton(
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
                            shape = CircleShape
                        ) {
                            Text("Save")
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                OutlinedTextField(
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
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${idx + 1}. ${preset?.name ?: "Missing preset"}",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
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
                                    Icon(Icons.Default.ArrowUpward, contentDescription = "Up", modifier = Modifier.size(16.dp))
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
                                    Icon(Icons.Default.ArrowDownward, contentDescription = "Down", modifier = Modifier.size(16.dp))
                                }
                            }
                            IconButton(
                                onClick = { presetIds = presetIds.filterIndexed { i, _ -> i != idx } },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                SectionHeader("Add Preset Step")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    availablePresets.forEach { preset ->
                        BatchChoicePill(label = "+ ${preset.name}", selected = false, onClick = { presetIds = presetIds + preset.id })
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                SectionHeader("Schedule")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkflowScheduleMode.entries.forEach { m ->
                        BatchChoicePill(label = m.label, selected = schedule.mode == m, onClick = { schedule = schedule.copy(mode = m) })
                    }
                }

                when (schedule.mode) {
                    WorkflowScheduleMode.INTERVAL -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(1, 6, 12, 24, 72, 168).forEach { hrs ->
                                BatchChoicePill(label = if (hrs >= 24) "${hrs / 24}d" else "${hrs}h", selected = schedule.intervalHours == hrs, onClick = { schedule = schedule.copy(intervalHours = hrs) })
                            }
                        }
                    }
                    WorkflowScheduleMode.WEEKLY -> {
                        val dayLabels = listOf(1 to "S", 2 to "M", 3 to "T", 4 to "W", 5 to "T", 6 to "F", 7 to "S")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BatchChoicePill(label = "Wi-Fi only", selected = schedule.requireWifi, onClick = { schedule = schedule.copy(requireWifi = !schedule.requireWifi) })
                        BatchChoicePill(label = "While charging", selected = schedule.requireCharging, onClick = { schedule = schedule.copy(requireCharging = !schedule.requireCharging) })
                    }
                }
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
        title = { Text("Folder Automation") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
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
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { p ->
                        BatchChoicePill(label = p.name, selected = presetId == p.id, onClick = { presetId = p.id; workflowId = null })
                    }
                }
                if (workflows.isNotEmpty()) {
                    Text("Or Run Workflow", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        workflows.forEach { wf ->
                            BatchChoicePill(label = wf.name, selected = workflowId == wf.id, onClick = { workflowId = wf.id; presetId = null })
                        }
                    }
                }
                SignedIntField("Settle delay (sec)", settleSeconds, Modifier.fillMaxWidth()) {
                    settleSeconds = it.coerceIn(1, 60)
                }
                BatchChoicePill(label = "Include subfolders", selected = includeSubfolders, onClick = { includeSubfolders = !includeSubfolders })
            }
        },
        confirmButton = {
            FilledTonalButton(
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
                enabled = folder.isNotBlank() && (presetId != null || workflowId != null)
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
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCopy(value) }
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
            Icon(Icons.Default.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(16.dp))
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
        title = { Text("EXIF Condition") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExifField.entries.forEach { f ->
                        BatchChoicePill(label = f.label, selected = field == f, onClick = { field = f })
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ExifConditionOperator.entries.forEach { o ->
                        BatchChoicePill(label = o.label, selected = op == o, onClick = { op = o })
                    }
                }
                if (op != ExifConditionOperator.EXISTS && op != ExifConditionOperator.MISSING) {
                    OutlinedTextField(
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
            FilledTonalButton(onClick = { onAdd(ExifCondition(field, op, value.trim())) }) {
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
        title = { Text("Add SMB / NAS") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = remoteName, onValueChange = { remoteName = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("Host / IP") }, singleLine = true)
                OutlinedTextField(value = share, onValueChange = { share = it }, label = { Text("Share / Path") }, singleLine = true)
                OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("Username") }, singleLine = true)
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = { onCreate(remoteName.trim(), host.trim(), user.trim(), pass, share.trim()) },
                enabled = remoteName.isNotBlank() && host.isNotBlank()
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
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CollisionPolicy.entries.forEach { policy ->
            BatchChoicePill(label = policy.label, selected = selected == policy, onClick = { onSelect(policy) })
        }
    }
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
        OutlinedTextField(
            value = path,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            singleLine = true,
            trailingIcon = {
                if (path.isNotEmpty()) {
                    IconButton(onClick = onClear) {
                        Icon(Icons.Default.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                    }
                }
            },
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onPick) {
            Icon(Icons.Default.FolderOpen, contentDescription = "Pick folder")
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
    OutlinedTextField(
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
internal fun BatchChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}
