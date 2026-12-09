package com.amresalehin.emregallery.ui

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.backup.*
import com.amresalehin.emregallery.data.MediaItem
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class BackupOperation {
    EXPORT,
    INSPECT,
    RESTORE
}

@Composable
fun BackupRestoreScreen(
    media: List<MediaItem>,
    onRestoreComplete: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current

    var summary by remember { mutableStateOf<LocalIntelligenceSummary?>(null) }
    var selectedExportCategories by remember { mutableStateOf(BackupCategory.entries.toSet()) }
    var encryptBackup by remember { mutableStateOf(false) }
    var exportPassphrase by remember { mutableStateOf("") }
    var exportPassphraseConfirm by remember { mutableStateOf("") }
    var showExportPassphrase by remember { mutableStateOf(false) }

    var activeOperation by remember { mutableStateOf<BackupOperation?>(null) }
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
    val isExporting = activeOperation == BackupOperation.EXPORT && progress != null
    val isRestoring = (activeOperation == BackupOperation.INSPECT || activeOperation == BackupOperation.RESTORE) && progress != null
    val allCategoriesSelected = selectedExportCategories.size == BackupCategory.entries.size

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
        keyboardController?.hide()
        errorMessage = null
        statusMessage = null
        activeOperation = BackupOperation.EXPORT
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
                val lockNote = if (result.encrypted) " · Encrypted" else ""
                statusMessage = "Exported $sizeText$lockNote · ${pluralize(result.databaseCount, "database")} · ${pluralize(result.fingerprintedMediaCount, "media link")}"
                if (encryptBackup) {
                    exportPassphrase = ""
                    exportPassphraseConfirm = ""
                }
            } catch (t: Throwable) {
                errorMessage = t.message ?: "Failed to export backup."
            } finally {
                progress = null
                activeOperation = null
            }
        }
    }

    fun inspectPickedBackup(uri: Uri, passphrase: String?) {
        errorMessage = null
        statusMessage = null
        passphrasePromptError = null
        activeOperation = BackupOperation.INSPECT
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
                activeOperation = null
            }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        inspectPickedBackup(uri, passphrase = null)
    }

    // Match IndexingStatusScreen & AiSettingsScreen surface tokens
    val lightAppearance = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val pageBackground = if (lightAppearance) Color(0xFFF7F7F7) else MaterialTheme.colorScheme.background
    val cardBackground = if (lightAppearance) Color.White else MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(
        1.dp,
        if (lightAppearance) Color(0xFFE5E7EB) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )

    val exportProgress = if (isExporting) (progress?.fraction ?: 0f).coerceIn(0f, 1f) else 0f
    val animatedExportProgress by animateFloatAsState(targetValue = exportProgress, label = "backup_export_progress")
    val restoreProgress = if (isRestoring) (progress?.fraction ?: 0f).coerceIn(0f, 1f) else 0f
    val animatedRestoreProgress by animateFloatAsState(targetValue = restoreProgress, label = "backup_restore_progress")

    val selectedBytes = remember(summary, selectedExportCategories) {
        summary?.let { s ->
            selectedExportCategories.sumOf { cat -> s.databaseSizeByCategory[cat] ?: 0L }
        }
    }
    val backupHeaderSubtitle = remember(summary, selectedExportCategories, allCategoriesSelected, selectedBytes) {
        val s = summary
        when {
            s == null -> "Inspecting local stores…"
            allCategoriesSelected -> "${Formatter.formatShortFileSize(context, s.totalDatabaseBytes)} on device"
            selectedExportCategories.isEmpty() -> "No categories selected"
            else -> "${selectedExportCategories.size} of ${BackupCategory.entries.size} selected · ${Formatter.formatShortFileSize(context, selectedBytes ?: 0L)}"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.statusBarsPadding())
            Spacer(Modifier.height(56.dp))

            // Dismissible completion or error feedback card
            AnimatedVisibility(visible = statusMessage != null || errorMessage != null) {
                val isError = errorMessage != null
                val message = errorMessage ?: statusMessage.orEmpty()
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isError) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                        } else {
                            cardBackground
                        }
                    ),
                    border = if (isError) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
                    } else {
                        cardBorder
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Default.Check,
                            contentDescription = null,
                            tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isError) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                statusMessage = null
                                errorMessage = null
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss",
                                tint = if (isError) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // 1. Backup Card (matching OcrIndexingCard / SemanticIndexingCard 26dp structure)
            Card(
                shape = RoundedCornerShape(26.dp),
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("backup_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Header Row: Circle Icon, Title + Size Subtitle, Dynamic Corner Box Pill
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(46.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Spacer(Modifier.width(16.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Backup",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isExporting) progress?.stage.orEmpty() else backupHeaderSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isExporting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(Modifier.width(12.dp))

                        BackupActionCornerPill(
                            label = if (isExporting) "${(exportProgress * 100f).roundToInt()}%" else "Export",
                            icon = Icons.Default.Download,
                            isActive = isExporting,
                            enabled = canExport,
                            onClick = {
                                keyboardController?.hide()
                                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                                createBackupLauncher.launch("emre-gallery-backup-$stamp.emrebak")
                            },
                            testTag = "backup_export_pill"
                        )
                    }

                    // Minimalist Divider with integrated 2dp Progress Indicator
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp)
                    ) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                            thickness = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (isExporting) {
                            LinearProgressIndicator(
                                progress = { animatedExportProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = Color.Transparent
                            )
                        }
                    }

                    // Body: Categories + Optional Passphrase Encryption
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Include",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            )

                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (allCategoriesSelected) {
                                    MaterialTheme.colorScheme.inverseSurface
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (allCategoriesSelected) {
                                        MaterialTheme.colorScheme.inverseSurface
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    }
                                ),
                                modifier = Modifier
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable(enabled = !isBusy) {
                                        selectedExportCategories = if (allCategoriesSelected) {
                                            emptySet()
                                        } else {
                                            BackupCategory.entries.toSet()
                                        }
                                    }
                                    .testTag("backup_select_all_pill")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                ) {
                                    Text(
                                        text = "All",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontSize = 13.sp,
                                            fontWeight = if (allCategoriesSelected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (allCategoriesSelected) {
                                                MaterialTheme.colorScheme.inverseOnSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            }
                                        )
                                    )
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            BackupCategory.entries.forEach { category ->
                                val checked = category in selectedExportCategories
                                val catBytes = summary?.databaseSizeByCategory?.get(category) ?: 0L
                                val detailText = remember(summary, category) {
                                    categorySummaryLine(category, summary)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(enabled = !isBusy) {
                                            selectedExportCategories = if (checked) {
                                                selectedExportCategories - category
                                            } else {
                                                selectedExportCategories + category
                                            }
                                        }
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = category.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = detailText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (catBytes > 0L) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = Formatter.formatShortFileSize(context, catBytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                            thickness = 1.dp
                        )

                        // Optional passphrase encryption toggle
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = !isBusy) {
                                    val next = !encryptBackup
                                    encryptBackup = next
                                    if (!next) {
                                        exportPassphrase = ""
                                        exportPassphraseConfirm = ""
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (encryptBackup) Icons.Default.Shield else Icons.Default.LockOpen,
                                    contentDescription = null,
                                    tint = if (encryptBackup) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = "Encrypt backup",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "AES-256-GCM passphrase",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = encryptBackup,
                                onCheckedChange = { enabled ->
                                    encryptBackup = enabled
                                    if (!enabled) {
                                        exportPassphrase = ""
                                        exportPassphraseConfirm = ""
                                    }
                                },
                                enabled = !isBusy
                            )
                        }

                        AnimatedVisibility(visible = encryptBackup) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                OutlinedTextField(
                                    value = exportPassphrase,
                                    onValueChange = { exportPassphrase = it },
                                    label = { Text("Passphrase (min 4 characters)") },
                                    singleLine = true,
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                    visualTransformation = if (showExportPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showExportPassphrase = !showExportPassphrase }) {
                                            Icon(
                                                imageVector = if (showExportPassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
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
                                    shape = RoundedCornerShape(14.dp),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    supportingText = if (passphraseMismatch) {
                                        { Text("Passphrases do not match") }
                                    } else null,
                                    visualTransformation = if (showExportPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            // 2. Restore Card (matching 26dp minimalist card structure)
            Card(
                shape = RoundedCornerShape(26.dp),
                colors = CardDefaults.cardColors(containerColor = cardBackground),
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("restore_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(46.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Restore,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Spacer(Modifier.width(16.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Restore",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isRestoring) {
                                    progress?.stage.orEmpty()
                                } else {
                                    "Import .emrebak snapshot"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isRestoring) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(Modifier.width(12.dp))

                        BackupActionCornerPill(
                            label = if (isRestoring) "${(restoreProgress * 100f).roundToInt()}%" else "Import",
                            icon = Icons.Default.FolderOpen,
                            isActive = isRestoring,
                            enabled = !isBusy,
                            onClick = { openBackupLauncher.launch(arrayOf("*/*")) },
                            testTag = "restore_choose_file_pill"
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp)
                    ) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                            thickness = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (isRestoring) {
                            LinearProgressIndicator(
                                progress = { animatedRestoreProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = Color.Transparent
                            )
                        }
                    }

                    Text(
                        text = "Inspect contents before restoring. Media links remap automatically on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)
                    )
                }
            }

            Spacer(Modifier.navigationBarsPadding())
            Spacer(Modifier.height(16.dp))
        }

        // Floating Top Bar: Back & Refresh Buttons (matching IndexingStatusScreen & AiSettingsScreen)
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                enabled = !isBusy,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .size(44.dp)
                    .testTag("backup_restore_back_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = if (!isBusy) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Surface(
                onClick = { refreshSummary() },
                enabled = !isBusy,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                modifier = Modifier
                    .size(44.dp)
                    .testTag("backup_restore_refresh_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh storage summary",
                        tint = if (!isBusy) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(20.dp)
                    )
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
                        shape = RoundedCornerShape(14.dp),
                        isError = passphrasePromptError != null,
                        supportingText = passphrasePromptError?.let { msg -> { Text(msg) } },
                        visualTransformation = if (showRestorePassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showRestorePassphrase = !showRestorePassphrase }) {
                                Icon(
                                    imageVector = if (showRestorePassphrase) Icons.Default.VisibilityOff else Icons.Default.Visibility,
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
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "$dateText · ${preview.manifest.deviceModel} · " +
                            Formatter.formatShortFileSize(context, preview.archiveSizeBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${pluralize(preview.manifest.mediaFingerprintCount, "media link")} · ${pluralize(preview.manifest.databaseFiles.size, "database")}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    // Category selector for restore
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        availableCats.forEach { cat ->
                            val checked = cat in pendingRestoreCategories
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        pendingRestoreCategories = if (checked) {
                                            pendingRestoreCategories - cat
                                        } else {
                                            pendingRestoreCategories + cat
                                        }
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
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
                                RestoreMode.REPLACE to "Replace",
                                RestoreMode.MERGE to "Merge"
                            ).forEach { (mode, label) ->
                                val selected = pendingRestoreMode == mode
                                Surface(
                                    onClick = { pendingRestoreMode = mode },
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.inverseSurface
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) {
                                            MaterialTheme.colorScheme.inverseSurface
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        }
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(36.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 10.dp)
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.inverseOnSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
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
                        activeOperation = BackupOperation.RESTORE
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
                                    append("Restored ${pluralize(res.restoredDatabaseCount, "database")}")
                                    if (res.collectionsRestored) append(" & curation")
                                    append(" · ${res.exactMatches} matched")
                                    if (res.remappedMatches > 0) append(" · ${res.remappedMatches} remapped")
                                    if (res.unmatchedCount > 0) append(" · ${res.unmatchedCount} unmatched")
                                }
                                refreshSummary()
                                onRestoreComplete()
                            } catch (t: Throwable) {
                                errorMessage = t.message ?: "Restore failed."
                            } finally {
                                progress = null
                                activeOperation = null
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

@Composable
private fun BackupActionCornerPill(
    label: String,
    icon: ImageVector,
    isActive: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val contentColor = when {
        isActive -> MaterialTheme.colorScheme.primary
        enabled -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    }
    Surface(
        onClick = onClick,
        enabled = enabled && !isActive,
        shape = RoundedCornerShape(14.dp),
        color = when {
            isActive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
            enabled -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
        },
        border = BorderStroke(
            1.dp,
            when {
                isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            }
        ),
        modifier = Modifier
            .height(40.dp)
            .defaultMinSize(minWidth = 92.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (isActive) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(6.dp))
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun pluralize(count: Int, singular: String, plural: String = "${singular}s"): String {
    return if (count == 1) "1 $singular" else "$count $plural"
}

private fun categorySummaryLine(
    category: BackupCategory,
    summary: LocalIntelligenceSummary?
): String {
    if (summary == null) return category.subtitle
    return when (category) {
        BackupCategory.COLLECTIONS -> {
            val parts = buildList {
                if (summary.customAlbumCount > 0) add(pluralize(summary.customAlbumCount, "album"))
                if (summary.favouriteCount > 0) add(pluralize(summary.favouriteCount, "favourite"))
                if (summary.archivedCount > 0) add("${summary.archivedCount} archived")
            }
            if (parts.isNotEmpty()) parts.joinToString(" · ") else "Albums, favourites, archive & tags"
        }
        BackupCategory.FACES -> {
            if (summary.namedPeopleCount > 0 || summary.faceCount > 0) {
                "${pluralize(summary.namedPeopleCount, "person", "people")} · ${pluralize(summary.faceCount, "face")}"
            } else {
                "Named people, clusters & embeddings"
            }
        }
        BackupCategory.OCR -> {
            if (summary.ocrDocumentCount > 0) {
                "${summary.ocrDocumentCount} indexed"
            } else {
                "Extracted text & search index"
            }
        }
        BackupCategory.AI_METADATA -> {
            if (summary.aiAnalysisCount > 0) {
                "${summary.aiAnalysisCount} analyzed"
            } else {
                "Descriptions, tags & suggested albums"
            }
        }
        BackupCategory.SEMANTIC -> {
            if (summary.semanticEmbeddingCount > 0) {
                pluralize(summary.semanticEmbeddingCount, "embedding")
            } else {
                "Visual & text embeddings"
            }
        }
        BackupCategory.EXIF_AND_MAP -> {
            if (summary.mappedLocationCount > 0) {
                pluralize(summary.mappedLocationCount, "map pin")
            } else {
                "Camera metadata & map locations"
            }
        }
    }
}
