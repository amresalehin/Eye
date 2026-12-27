package com.amresalehin.emregallery.studio.backup

import com.amresalehin.emregallery.core.ui.EmreTextField
import android.content.ActivityNotFoundException
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material3.ExperimentalMaterial3Api
import com.amresalehin.emregallery.gallery.home.rememberGalleryFlingBehavior

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRestoreScreen(
    media: List<MediaItem>,
    onRestoreComplete: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()

    val uiState by BackupRestoreUiController.uiState.collectAsState()
    val currentMedia by rememberUpdatedState(media)
    val currentOnRestoreComplete by rememberUpdatedState(onRestoreComplete)

    // Keep sensitive passphrase inputs in transient UI state rather than SavedState Bundle;
    // active export passphrases are captured in BackupRestoreUiController before SAF launches.
    var exportPassphrase by remember { mutableStateOf("") }
    var exportPassphraseConfirm by remember { mutableStateOf("") }
    var showExportPassphrase by remember { mutableStateOf(false) }

    var restorePassphraseInput by remember { mutableStateOf("") }
    var showRestorePassphrase by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        BackupRestoreUiController.refreshSummary(context)
    }

    // Clear sensitive restore passphrase input whenever the passphrase prompt closes.
    LaunchedEffect(uiState.showPassphrasePrompt) {
        if (!uiState.showPassphrasePrompt) {
            restorePassphraseInput = ""
            showRestorePassphrase = false
        }
    }

    // Scroll feedback banner into view when a new status or error message appears.
    LaunchedEffect(uiState.statusMessage, uiState.errorMessage) {
        if (uiState.statusMessage != null || uiState.errorMessage != null) {
            listState.animateScrollToItem(0)
        }
    }

    val summary = uiState.summary
    val selectedExportCategories = uiState.selectedExportCategories
    val encryptBackup = uiState.encryptBackup
    val progress = uiState.progress
    val isBusy = uiState.isBusy
    val isExporting = uiState.isExporting
    val isInspecting = uiState.isInspecting
    val isRestoring = uiState.isRestoring
    val controlsEnabled = !isBusy && !uiState.isLaunchingPicker
    val allCategoriesSelected = selectedExportCategories.size == BackupCategory.entries.size
    val encryptionRequiredBySelection = selectedExportCategories.any { it.requiresEncryption }

    // Block system back gestures while an export, inspection, or restore is in progress
    // so it matches the disabled floating Back button.
    BackHandler(enabled = isBusy) { /* Intentionally blocked while operation runs */ }

    val passphraseTooShort = encryptBackup &&
        exportPassphrase.isNotEmpty() &&
        exportPassphrase.length < 4
    val passphraseMismatch = encryptBackup &&
        exportPassphraseConfirm.isNotEmpty() &&
        exportPassphrase != exportPassphraseConfirm
    val canExport = controlsEnabled &&
        selectedExportCategories.isNotEmpty() &&
        (!encryptBackup || (exportPassphrase.length >= 4 && exportPassphrase == exportPassphraseConfirm))

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        keyboardController?.hide()
        BackupRestoreUiController.onExportPickerResult(
            context = context,
            uri = uri,
            media = currentMedia,
            onEncryptedExportSucceeded = {
                exportPassphrase = ""
                exportPassphraseConfirm = ""
                showExportPassphrase = false
            }
        )
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        BackupRestoreUiController.onImportPickerResult(context = context, uri = uri)
    }

    // Match Material 3 dynamic surface tokens across Settings & Indexing Status
    val pageBackground = MaterialTheme.colorScheme.background
    val cardBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBorder = BorderStroke(
        1.dp,
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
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
    val backupHeaderSubtitle = remember(summary, uiState.isRefreshingSummary, selectedExportCategories, allCategoriesSelected, selectedBytes) {
        val s = summary
        when {
            s == null -> if (uiState.isRefreshingSummary) "Calculating…" else ""
            allCategoriesSelected -> Formatter.formatShortFileSize(context, s.totalDatabaseBytes)
            selectedExportCategories.isEmpty() -> "0 selected"
            else -> "${selectedExportCategories.size} of ${BackupCategory.entries.size} · ${Formatter.formatShortFileSize(context, selectedBytes ?: 0L)}"
        }
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        val backupHaptic = LocalHapticFeedback.current
        val backupPullRefreshState = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshingSummary,
            onRefresh = {
                backupHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (!isBusy) BackupRestoreUiController.refreshSummary(context)
            },
            modifier = Modifier.fillMaxSize(),
            state = backupPullRefreshState,
            indicator = {}
        ) {
        LazyColumn(
            flingBehavior = rememberGalleryFlingBehavior(),
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = statusBarTop + 68.dp,
                bottom = 32.dp + navBottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Dismissible completion or error feedback card
            if (uiState.statusMessage != null || uiState.errorMessage != null) {
                item(key = "feedback_banner") {
                    val isError = uiState.errorMessage != null
                    val message = uiState.errorMessage ?: uiState.statusMessage.orEmpty()
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (isError) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                        } else {
                            cardBackground
                        },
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
                                imageVector = if (isError) Icons.Default.ErrorOutline else Icons.Outlined.Check,
                                contentDescription = null,
                                tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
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
                                onClick = { BackupRestoreUiController.dismissFeedback() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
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
            }

            // 1. Summary & Export Hero Card (matching StorageAndDataScreen)
            item(key = "backup_card") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = cardBackground,
                    border = cardBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.CloudDownload,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isExporting) {
                                        "Exporting ${(exportProgress * 100f).roundToInt()}%"
                                    } else {
                                        backupHeaderSubtitle.ifEmpty { "Backup" }
                                    },
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                val subLine = if (isExporting) {
                                    progress?.stage.orEmpty()
                                } else {
                                    "${selectedExportCategories.size} of ${BackupCategory.entries.size} selected"
                                }
                                if (subLine.isNotEmpty()) {
                                    Text(
                                        text = subLine,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                        }

                        if (isExporting) {
                            Spacer(Modifier.height(14.dp))
                            LinearProgressIndicator(
                                progress = { animatedExportProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                        }

                        Spacer(Modifier.height(14.dp))

                        Button(
                            onClick = {
                                keyboardController?.hide()
                                if (!BackupRestoreUiController.prepareExportPicker(exportPassphrase, exportPassphraseConfirm)) {
                                    return@Button
                                }
                                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                                try {
                                    createBackupLauncher.launch("emre-gallery-backup-$stamp.emrebak")
                                } catch (_: ActivityNotFoundException) {
                                    BackupRestoreUiController.onPickerLaunchFailed(
                                        "No file manager is available to save backup files."
                                    )
                                } catch (_: SecurityException) {
                                    BackupRestoreUiController.onPickerLaunchFailed(
                                        "Storage access was denied by the system file picker."
                                    )
                                }
                            },
                            enabled = canExport && !isExporting,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("backup_export_pill")
                        ) {
                            if (isExporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("Exporting...")
                            } else {
                                Text("Export Backup")
                            }
                        }
                    }
                }
            }

            // 2. Section: Data Categories (each category as its own separate card)
            item(key = "backup_data_section_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Data",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        onClick = {
                            if (controlsEnabled) {
                                BackupRestoreUiController.toggleSelectAllExportCategories()
                            }
                        },
                        enabled = controlsEnabled,
                        shape = CircleShape,
                        color = if (allCategoriesSelected) {
                            MaterialTheme.colorScheme.inverseSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = if (allCategoriesSelected) {
                            null
                        } else {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                        },
                        modifier = Modifier.testTag("backup_select_all_pill")
                    ) {
                        Text(
                            text = "All",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (allCategoriesSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (allCategoriesSelected) {
                                MaterialTheme.colorScheme.inverseOnSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            BackupCategory.entries.forEach { category ->
                item(key = "backup_category_${category.id}") {
                    val checked = category in selectedExportCategories
                    val catBytes = summary?.databaseSizeByCategory?.get(category) ?: 0L
                    val detailText = remember(summary, category) {
                        categorySummaryLine(category, summary)
                    }
                    val sizeText = remember(catBytes, detailText) {
                        val sizePart = if (catBytes > 0L) Formatter.formatShortFileSize(context, catBytes) else null
                        listOfNotNull(sizePart, detailText).joinToString(" · ").ifEmpty { "Ready" }
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .clickable(enabled = controlsEnabled) {
                                BackupRestoreUiController.toggleExportCategory(category)
                            },
                        shape = RoundedCornerShape(22.dp),
                        color = cardBackground,
                        border = cardBorder
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = backupCategoryIcon(category),
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = category.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = sizeText,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = null,
                                tint = if (checked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            // 3. Section: Security (Standalone Encryption Card)
            item(key = "backup_security_section_header") {
                BackupSectionLabel("Security")
            }

            item(key = "backup_encryption_card") {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = cardBackground,
                    border = cardBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = controlsEnabled && !encryptionRequiredBySelection) {
                                    val next = !encryptBackup
                                    BackupRestoreUiController.setEncryptBackup(next)
                                    if (!next) {
                                        exportPassphrase = ""
                                        exportPassphraseConfirm = ""
                                        showExportPassphrase = false
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (encryptBackup) Icons.Default.Shield else Icons.Outlined.LockOpen,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Encrypt backup",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = when {
                                        encryptionRequiredBySelection -> "Required for Locked Folder Vault"
                                        encryptBackup -> "Passphrase protected"
                                        else -> "Optional passphrase"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = encryptBackup,
                                onCheckedChange = { enabled ->
                                    BackupRestoreUiController.setEncryptBackup(enabled)
                                    if (!enabled) {
                                        exportPassphrase = ""
                                        exportPassphraseConfirm = ""
                                        showExportPassphrase = false
                                    }
                                },
                                enabled = controlsEnabled && !encryptionRequiredBySelection
                            )
                        }

                        AnimatedVisibility(visible = encryptBackup) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                EmreTextField(
                                    value = exportPassphrase,
                                    onValueChange = { exportPassphrase = it },
                                    label = { Text("Passphrase (min 4 characters)") },
                                    singleLine = true,
                                    enabled = controlsEnabled,
                                    isError = passphraseTooShort,
                                    supportingText = if (passphraseTooShort) {
                                        { Text("At least 4 characters required") }
                                    } else null,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password,
                                        autoCorrectEnabled = false,
                                        imeAction = ImeAction.Next
                                    ),
                                    visualTransformation = if (showExportPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showExportPassphrase = !showExportPassphrase }) {
                                            Icon(
                                                imageVector = if (showExportPassphrase) Icons.Default.VisibilityOff else Icons.Outlined.Visibility,
                                                contentDescription = "Toggle passphrase visibility"
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                EmreTextField(
                                    value = exportPassphraseConfirm,
                                    onValueChange = { exportPassphraseConfirm = it },
                                    label = { Text("Confirm passphrase") },
                                    singleLine = true,
                                    enabled = controlsEnabled,
                                    isError = passphraseMismatch,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Password,
                                        autoCorrectEnabled = false,
                                        imeAction = ImeAction.Done
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = { keyboardController?.hide() }
                                    ),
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

            // 4. Section: Restore
            item(key = "backup_restore_section_header") {
                BackupSectionLabel("Restore")
            }

            item(key = "restore_card") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = cardBackground,
                    border = cardBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("restore_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                modifier = Modifier.size(44.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.Restore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Import Backup",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (isRestoring) {
                                        progress?.stage.orEmpty()
                                    } else {
                                        "Choose .emrebak archive"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }

                        if (isRestoring) {
                            Spacer(Modifier.height(14.dp))
                            LinearProgressIndicator(
                                progress = { animatedRestoreProgress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(CircleShape),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                        }

                        Spacer(Modifier.height(14.dp))

                        Button(
                            onClick = {
                                keyboardController?.hide()
                                if (!BackupRestoreUiController.prepareImportPicker()) {
                                    return@Button
                                }
                                try {
                                    openBackupLauncher.launch(arrayOf("*/*"))
                                } catch (_: ActivityNotFoundException) {
                                    BackupRestoreUiController.onPickerLaunchFailed(
                                        "No file manager is available to choose a backup file."
                                    )
                                } catch (_: SecurityException) {
                                    BackupRestoreUiController.onPickerLaunchFailed(
                                        "Storage access was denied by the system file picker."
                                    )
                                }
                            },
                            enabled = controlsEnabled && !isRestoring,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("restore_choose_file_pill")
                        ) {
                            if (isRestoring) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    if (isInspecting) {
                                        "Inspecting ${(restoreProgress * 100f).roundToInt()}%"
                                    } else {
                                        "Restoring ${(restoreProgress * 100f).roundToInt()}%"
                                    }
                                )
                            } else {
                                Text("Import Backup")
                            }
                        }
                    }
                }
            }
        }
        }

        // Floating Top Bar (matching StorageAndDataScreen & MetadataSettingsScreen)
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
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        tint = if (!isBusy) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            ) {
                Text(
                    text = "Backup & Restore",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }

            Surface(
                onClick = { BackupRestoreUiController.refreshSummary(context) },
                enabled = !isBusy && !uiState.isRefreshingSummary,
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
                    if (uiState.isRefreshingSummary) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh storage summary",
                            tint = if (!isBusy) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    // Passphrase Prompt Dialog for encrypted restore archives
    val passphraseUri = uiState.pendingRestoreUri
    if (uiState.showPassphrasePrompt && passphraseUri != null) {
        val submitPassphrase = {
            if (restorePassphraseInput.isNotEmpty() && !isBusy) {
                keyboardController?.hide()
                BackupRestoreUiController.inspectPickedBackup(
                    context = context,
                    uri = passphraseUri,
                    passphrase = restorePassphraseInput,
                    onUnlocked = {
                        restorePassphraseInput = ""
                        showRestorePassphrase = false
                    }
                )
            }
        }
        AlertDialog(
            onDismissRequest = {
                if (!isBusy) {
                    BackupRestoreUiController.dismissPassphrasePrompt()
                }
            },
            icon = { Icon(Icons.Default.Key, contentDescription = null) },
            title = { Text("Encrypted Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    EmreTextField(
                        value = restorePassphraseInput,
                        onValueChange = {
                            restorePassphraseInput = it
                            if (uiState.passphrasePromptError != null) {
                                BackupRestoreUiController.clearPassphrasePromptError()
                            }
                        },
                        label = { Text("Passphrase") },
                        singleLine = true,
                        enabled = !isBusy,
                        isError = uiState.passphrasePromptError != null,
                        supportingText = uiState.passphrasePromptError?.let { msg -> { Text(msg) } },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { submitPassphrase() }
                        ),
                        visualTransformation = if (showRestorePassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { showRestorePassphrase = !showRestorePassphrase },
                                enabled = !isBusy
                            ) {
                                Icon(
                                    imageVector = if (showRestorePassphrase) Icons.Default.VisibilityOff else Icons.Outlined.Visibility,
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
                    onClick = submitPassphrase
                ) {
                    if (isInspecting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Unlocking…")
                    } else {
                        Text("Unlock")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = { BackupRestoreUiController.dismissPassphrasePrompt() }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    // Backup Preview & Confirmation Dialog
    val preview = uiState.pendingPreview
    val restoreUri = uiState.pendingRestoreUri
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
                    BackupRestoreUiController.dismissRestorePreview()
                }
            },
            icon = { Icon(Icons.Outlined.Restore, contentDescription = null) },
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
                            val checked = cat in uiState.pendingRestoreCategories
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !isBusy) {
                                        BackupRestoreUiController.togglePendingRestoreCategory(cat)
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

                    // Merge vs replace toggle whenever any restore category is selected
                    if (uiState.pendingRestoreCategories.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            listOf(
                                RestoreMode.REPLACE to "Replace",
                                RestoreMode.MERGE to "Merge"
                            ).forEach { (mode, label) ->
                                val selected = uiState.pendingRestoreMode == mode
                                Surface(
                                    onClick = { BackupRestoreUiController.setPendingRestoreMode(mode) },
                                    enabled = !isBusy,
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
                                            softWrap = false,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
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
                    enabled = uiState.pendingRestoreCategories.isNotEmpty() && !isBusy,
                    onClick = {
                        BackupRestoreUiController.startRestore(
                            context = context,
                            media = currentMedia,
                            onRestoreComplete = { currentOnRestoreComplete() }
                        )
                    }
                ) {
                    Text("Restore")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = { BackupRestoreUiController.dismissRestorePreview() }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun pluralize(count: Int, singular: String, plural: String = "${singular}s"): String {
    return if (count == 1) "1 $singular" else "$count $plural"
}

private fun categorySummaryLine(
    category: BackupCategory,
    summary: LocalIntelligenceSummary?
): String? {
    if (summary == null) return null
    return when (category) {
        BackupCategory.COLLECTIONS -> {
            val parts = buildList {
                if (summary.customAlbumCount > 0) add(pluralize(summary.customAlbumCount, "album"))
                if (summary.favouriteCount > 0) add(pluralize(summary.favouriteCount, "favourite"))
                if (summary.archivedCount > 0) add("${summary.archivedCount} archived")
            }
            parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        }
        BackupCategory.FACES -> {
            if (summary.namedPeopleCount > 0 || summary.faceCount > 0) {
                "${pluralize(summary.namedPeopleCount, "person", "people")} · ${pluralize(summary.faceCount, "face")}"
            } else null
        }
        BackupCategory.OCR -> {
            if (summary.ocrDocumentCount > 0) "${summary.ocrDocumentCount} indexed" else null
        }
        BackupCategory.AI_METADATA -> {
            if (summary.aiAnalysisCount > 0) "${summary.aiAnalysisCount} analyzed" else null
        }
        BackupCategory.SEMANTIC -> {
            if (summary.semanticEmbeddingCount > 0) pluralize(summary.semanticEmbeddingCount, "embedding") else null
        }
        BackupCategory.EXIF_AND_MAP -> {
            if (summary.mappedLocationCount > 0) pluralize(summary.mappedLocationCount, "map pin") else null
        }
        BackupCategory.SETTINGS_AND_WORKFLOWS -> {
            val parts = buildList {
                add("Preferences")
                if (summary.workflowFileCount > 0) add(pluralize(summary.workflowFileCount, "workflow file"))
            }
            parts.joinToString(" · ")
        }
        BackupCategory.TRANSCRIPTS_AND_TIMELINE -> {
            val parts = buildList {
                if (summary.transcriptCount > 0) add(pluralize(summary.transcriptCount, "transcript"))
                if (summary.timelineFileCount > 0) add(pluralize(summary.timelineFileCount, "timeline file"))
            }
            parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        }
        BackupCategory.LOCKED_VAULT -> {
            if (summary.lockedVaultFileCount > 0) {
                "${pluralize(summary.lockedVaultFileCount, "vault file")} · Encrypted only"
            } else {
                "Encrypted only"
            }
        }
    }
}

@Composable
private fun BackupSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp)
    )
}

private fun backupCategoryIcon(category: BackupCategory): ImageVector = when (category) {
    BackupCategory.COLLECTIONS -> Icons.Default.PhotoLibrary
    BackupCategory.FACES -> Icons.Outlined.Face
    BackupCategory.OCR -> Icons.Outlined.Search
    BackupCategory.AI_METADATA -> Icons.Outlined.AutoAwesome
    BackupCategory.SEMANTIC -> Icons.Default.Storage
    BackupCategory.EXIF_AND_MAP -> Icons.Default.Map
    BackupCategory.SETTINGS_AND_WORKFLOWS -> Icons.Outlined.Tune
    BackupCategory.TRANSCRIPTS_AND_TIMELINE -> Icons.Outlined.History
    BackupCategory.LOCKED_VAULT -> Icons.Outlined.Lock
}
