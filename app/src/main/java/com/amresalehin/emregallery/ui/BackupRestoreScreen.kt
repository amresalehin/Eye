package com.amresalehin.emregallery.ui

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.amresalehin.emregallery.backup.*
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupRestoreScreen(
    media: List<MediaItem>,
    onRestoreComplete: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var summary by remember { mutableStateOf<LocalIntelligenceSummary?>(null) }
    var selectedExportCategories by remember { mutableStateOf(BackupCategory.entries.toSet()) }
    var encryptBackup by remember { mutableStateOf(false) }
    var exportPassphrase by remember { mutableStateOf("") }
    var exportPassphraseConfirm by remember { mutableStateOf("") }
    var showExportPassphrase by remember { mutableStateOf(false) }

    var progress by remember { mutableStateOf<BackupProgress?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Pending restore state
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var pendingRestorePassphrase by remember { mutableStateOf<String?>(null) }
    var pendingPreview by remember { mutableStateOf<BackupPreview?>(null) }
    var pendingRestoreCategories by remember { mutableStateOf(BackupCategory.entries.toSet()) }
    var pendingRestoreMode by remember { mutableStateOf(RestoreMode.REPLACE) }

    // Passphrase prompt dialog state (when inspecting an encrypted archive)
    var showPassphrasePrompt by remember { mutableStateOf(false) }
    var restorePassphraseInput by remember { mutableStateOf("") }
    var showRestorePassphrase by remember { mutableStateOf(false) }
    var passphrasePromptError by remember { mutableStateOf<String?>(null) }

    fun refreshSummary() {
        scope.launch {
            summary = runCatching { IntelligenceBackupManager.inspectLocalSummary(context) }.getOrNull()
        }
    }

    LaunchedEffect(Unit) {
        refreshSummary()
    }

    val isBusy = progress != null
    val passphraseMismatch = encryptBackup &&
        exportPassphraseConfirm.isNotEmpty() &&
        exportPassphrase != exportPassphraseConfirm
    val canExport = !isBusy &&
        selectedExportCategories.isNotEmpty() &&
        (!encryptBackup || (exportPassphrase.length >= 4 && exportPassphrase == exportPassphraseConfirm))

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        errorMessage = null
        statusMessage = null
        scope.launch {
            try {
                val result = IntelligenceBackupManager.exportBackup(
                    context = context,
                    outputUri = uri,
                    currentMedia = media,
                    options = BackupOptions(
                        categories = selectedExportCategories,
                        passphrase = if (encryptBackup) exportPassphrase else null
                    ),
                    onProgress = { progress = it }
                )
                val sizeText = Formatter.formatShortFileSize(context, result.bytesWritten)
                val lockNote = if (result.encrypted) " (AES-256-GCM encrypted)" else ""
                statusMessage = "Exported $sizeText$lockNote · ${result.databaseCount} databases · ${result.fingerprintedMediaCount} portable media links."
                if (encryptBackup) {
                    exportPassphrase = ""
                    exportPassphraseConfirm = ""
                }
            } catch (t: Throwable) {
                errorMessage = t.message ?: "Failed to export backup."
            } finally {
                progress = null
            }
        }
    }

    fun inspectPickedBackup(uri: Uri, passphrase: String?) {
        errorMessage = null
        statusMessage = null
        passphrasePromptError = null
        scope.launch {
            progress = BackupProgress("Inspecting backup…", 0.35f)
            try {
                val preview = IntelligenceBackupManager.inspectBackupFile(context, uri, passphrase)
                pendingRestoreUri = uri
                pendingRestorePassphrase = passphrase
                pendingPreview = preview
                pendingRestoreCategories = preview.manifest.categories
                    .mapNotNull { BackupCategory.fromId(it) }
                    .toSet()
                showPassphrasePrompt = false
                restorePassphraseInput = ""
            } catch (_: BackupPassphraseRequiredException) {
                pendingRestoreUri = uri
                showPassphrasePrompt = true
            } catch (e: InvalidBackupPassphraseException) {
                pendingRestoreUri = uri
                showPassphrasePrompt = true
                passphrasePromptError = e.message ?: "Incorrect passphrase."
            } catch (t: Throwable) {
                errorMessage = t.message ?: "Could not read backup file."
            } finally {
                progress = null
            }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        inspectPickedBackup(uri, passphrase = null)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Header matching AboutScreen & AiSettingsScreen
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, enabled = !isBusy) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to settings")
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "Backup & Restore",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "Portable snapshot of local intelligence & curation",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Active progress banner
            if (progress != null) {
                item {
                    val p = progress!!
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                p.stage,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            LinearProgressIndicator(
                                progress = { p.fraction.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // Completion or error banner
            if (statusMessage != null) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                statusMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            if (errorMessage != null) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                errorMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Local Intelligence Summary Card
            item {
                val s = summary
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Default.Storage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    "On-Device Intelligence",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (s != null) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        Formatter.formatShortFileSize(context, s.totalDatabaseBytes),
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        if (s == null) {
                            Text(
                                "Inspecting local stores…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                "${s.customAlbumCount} albums · ${s.favouriteCount} favourites · " +
                                    "${s.namedPeopleCount} named people (${s.faceCount} faces) · " +
                                    "${s.ocrDocumentCount} OCR · ${s.aiAnalysisCount} AI · " +
                                    "${s.semanticEmbeddingCount} semantic · ${s.mappedLocationCount} map pins",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Export Backup Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.Download,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                "Create Backup",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Text(
                            "Packages selected local indexes and curation into a portable .emrebak file with media fingerprints so links automatically remap on a new device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            BackupCategory.entries.forEach { category ->
                                val checked = category in selectedExportCategories
                                val catBytes = summary?.databaseSizeByCategory?.get(category) ?: 0L
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !isBusy) {
                                            selectedExportCategories = if (checked) {
                                                selectedExportCategories - category
                                            } else {
                                                selectedExportCategories + category
                                            }
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            category.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            category.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (catBytes > 0L) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            Formatter.formatShortFileSize(context, catBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                        // Optional passphrase encryption toggle
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isBusy) { encryptBackup = !encryptBackup },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    if (encryptBackup) Icons.Default.Shield else Icons.Default.LockOpen,
                                    contentDescription = null,
                                    tint = if (encryptBackup) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        "Encrypt with passphrase",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        "Portable AES-256-GCM (PBKDF2)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = encryptBackup,
                                onCheckedChange = { encryptBackup = it },
                                enabled = !isBusy
                            )
                        }

                        if (encryptBackup) {
                            OutlinedTextField(
                                value = exportPassphrase,
                                onValueChange = { exportPassphrase = it },
                                label = { Text("Passphrase (min 4 characters)") },
                                singleLine = true,
                                enabled = !isBusy,
                                visualTransformation = if (showExportPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showExportPassphrase = !showExportPassphrase }) {
                                        Icon(
                                            if (showExportPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = "Toggle passphrase visibility"
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = exportPassphraseConfirm,
                                onValueChange = { exportPassphraseConfirm = it },
                                label = { Text("Confirm passphrase") },
                                singleLine = true,
                                enabled = !isBusy,
                                isError = passphraseMismatch,
                                supportingText = if (passphraseMismatch) {
                                    { Text("Passphrases do not match") }
                                } else null,
                                visualTransformation = if (showExportPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Button(
                            onClick = {
                                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                                createBackupLauncher.launch("emre-gallery-backup-$stamp.emrebak")
                            },
                            enabled = canExport,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Export Backup (.emrebak)")
                        }
                    }
                }
            }

            // Restore Backup Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.Restore,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                "Restore Backup",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Text(
                            "Select a .emrebak archive to inspect its contents before restoring. MediaStore URIs are automatically matched to this device by path, filename, size, and capture time.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedButton(
                            onClick = { openBackupLauncher.launch(arrayOf("*/*")) },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Choose Backup File")
                        }
                    }
                }
            }
        }
    }

    // Passphrase Prompt Dialog for encrypted restore archives
    if (showPassphrasePrompt && pendingRestoreUri != null) {
        AlertDialog(
            onDismissRequest = {
                if (!isBusy) {
                    showPassphrasePrompt = false
                    restorePassphraseInput = ""
                    passphrasePromptError = null
                }
            },
            icon = { Icon(Icons.Default.Key, contentDescription = null) },
            title = { Text("Encrypted Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Enter the passphrase used when creating this backup.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = restorePassphraseInput,
                        onValueChange = {
                            restorePassphraseInput = it
                            passphrasePromptError = null
                        },
                        label = { Text("Passphrase") },
                        singleLine = true,
                        isError = passphrasePromptError != null,
                        supportingText = passphrasePromptError?.let { msg -> { Text(msg) } },
                        visualTransformation = if (showRestorePassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showRestorePassphrase = !showRestorePassphrase }) {
                                Icon(
                                    if (showRestorePassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle passphrase visibility"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = restorePassphraseInput.isNotEmpty() && !isBusy,
                    onClick = {
                        pendingRestoreUri?.let { uri ->
                            inspectPickedBackup(uri, restorePassphraseInput)
                        }
                    }
                ) {
                    Text("Unlock")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = {
                        showPassphrasePrompt = false
                        restorePassphraseInput = ""
                        passphrasePromptError = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    // Backup Preview & Confirmation Dialog
    val preview = pendingPreview
    val restoreUri = pendingRestoreUri
    if (preview != null && restoreUri != null) {
        val dateText = remember(preview.manifest.createdAtMillis) {
            if (preview.manifest.createdAtMillis > 0L) {
                SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.getDefault())
                    .format(Date(preview.manifest.createdAtMillis))
            } else "Unknown date"
        }
        val availableCats = remember(preview.manifest.categories) {
            preview.manifest.categories.mapNotNull { BackupCategory.fromId(it) }
        }

        AlertDialog(
            onDismissRequest = {
                if (!isBusy) {
                    pendingPreview = null
                    pendingRestorePassphrase = null
                }
            },
            icon = { Icon(Icons.Default.Restore, contentDescription = null) },
            title = { Text("Restore Snapshot?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "$dateText · ${preview.manifest.deviceModel} · " +
                            Formatter.formatShortFileSize(context, preview.archiveSizeBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${preview.manifest.mediaFingerprintCount} portable media links · ${preview.manifest.databaseFiles.size} databases",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    // Category selector for restore
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        availableCats.forEach { cat ->
                            val checked = cat in pendingRestoreCategories
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        pendingRestoreCategories = if (checked) {
                                            pendingRestoreCategories - cat
                                        } else {
                                            pendingRestoreCategories + cat
                                        }
                                    }
                                    .padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                    contentDescription = null,
                                    tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(cat.title, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    // Curation merge vs replace toggle when collections are selected
                    if (BackupCategory.COLLECTIONS in pendingRestoreCategories) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            listOf(
                                RestoreMode.REPLACE to "Replace curation",
                                RestoreMode.MERGE to "Merge curation"
                            ).forEach { (mode, label) ->
                                val selected = pendingRestoreMode == mode
                                Surface(
                                    onClick = { pendingRestoreMode = mode },
                                    shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                    ) {
                                        Text(
                                            label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = pendingRestoreCategories.isNotEmpty() && !isBusy,
                    onClick = {
                        val catsToRestore = pendingRestoreCategories
                        val modeToUse = pendingRestoreMode
                        val passToUse = pendingRestorePassphrase
                        pendingPreview = null
                        pendingRestorePassphrase = null
                        errorMessage = null
                        statusMessage = null
                        scope.launch {
                            try {
                                val res = IntelligenceBackupManager.restoreBackup(
                                    context = context,
                                    inputUri = restoreUri,
                                    currentMedia = media,
                                    passphrase = passToUse,
                                    restoreMode = modeToUse,
                                    selectedCategories = catsToRestore,
                                    onProgress = { progress = it }
                                )
                                statusMessage = buildString {
                                    append("Restored ${res.restoredDatabaseCount} databases")
                                    if (res.collectionsRestored) append(" & curation")
                                    append(" · ${res.exactMatches} matched")
                                    if (res.remappedMatches > 0) append(" · ${res.remappedMatches} remapped")
                                    if (res.unmatchedCount > 0) append(" · ${res.unmatchedCount} unmatched")
                                    append(".")
                                }
                                refreshSummary()
                                onRestoreComplete()
                            } catch (t: Throwable) {
                                errorMessage = t.message ?: "Restore failed."
                            } finally {
                                progress = null
                            }
                        }
                    }
                ) {
                    Text("Restore")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = {
                        pendingPreview = null
                        pendingRestorePassphrase = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}
