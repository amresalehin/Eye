package com.amresalehin.emre.files.telegram

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import kotlinx.coroutines.launch
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Add
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.rclone.RcloneEngine
import com.amresalehin.emre.files.rclone.RcloneRemote
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TelegramDriveSettingsTab(
    repository: TelegramDriveRepository,
    accounts: List<TelegramAccountProfile> = emptyList(),
    activeAccountId: String = TelegramAccountProfile.DEFAULT_ACCOUNT_ID,
    onSwitchAccount: (String) -> Unit = {},
    onAddAccount: () -> Unit = {},
    onExportManifest: () -> Unit,
    onImportManifest: () -> Unit,
    onPickBackupFolder: () -> Unit,
    onPickDownloadFolder: () -> Unit,
    onOpenWatchedFolders: () -> Unit = {},
    onMessage: (String) -> Unit,
    listState: LazyListState = rememberLazyListState()
) {
    val coroutineScope = rememberCoroutineScope()
    val showBackToTop by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 1 }
    }
    val context = LocalContext.current
    val sessionPassword by repository.sessionVault.sessionPassword.collectAsState()
    val isVaultUnlocked = sessionPassword != null
    var isPasswordConfigured by remember { mutableStateOf(repository.masterPassword.isPasswordSet()) }
    var biometricEnabled by remember { mutableStateOf(repository.secureStore.isBiometricEnabled()) }

    val autoBackupEnabled by repository.autoBackupEnabled.collectAsState()
    val backupWifiOnly by repository.backupWifiOnly.collectAsState()
    val freeUpAfterUpload by repository.freeUpSpaceAfterUpload.collectAsState()
    val backupFolders by repository.backupFolders.collectAsState()
    val lastBackupTime by repository.lastBackupTime.collectAsState()
    val backupDestinationChatId by repository.backupDestinationChatId.collectAsState()
    val allFolders by remember { repository.observeAllFolders() }.collectAsState(initial = emptyList())
    val channelFolders = remember(allFolders) { allFolders.filter { !it.isVirtual } }

    val cacheSizeLimit by repository.cacheSizeLimit.collectAsState()
    val cacheAgeLimit by repository.cacheAgeLimit.collectAsState()
    val autoThumbnails by repository.thumbnailAutoDownload.collectAsState()
    val totalCloudUsed by repository.observeTotalCloudStorageUsed().collectAsState(initial = 0L)
    val typeStats by repository.observeCloudFileTypeStats().collectAsState(initial = emptyList())
    val scopedCacheBytes by repository.observeScopedCacheSize().collectAsState(initial = 0L)

    var cacheStats by remember { mutableStateOf(TelegramCacheStats()) }
    var cloudBackups by remember { mutableStateOf<List<CloudBackup>>(emptyList()) }
    val uploadMode by repository.uploadMode.collectAsState()
    val splitThresholdMode by repository.splitThresholdMode.collectAsState()
    val defaultEncryptOnUpload by repository.defaultEncryptOnUpload.collectAsState()
    val rcloneMirrorRemote by repository.rcloneMirrorRemote.collectAsState()
    val rcloneMirrorPath by repository.rcloneMirrorPath.collectAsState()
    val rcloneMirrorEnabled by repository.rcloneMirrorEnabled.collectAsState()

    var showPasswordDialog by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showBackupDestDialog by remember { mutableStateOf(false) }
    var showRcloneMirrorDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        repository.getScopedCacheStats { cacheStats = it }
        repository.fetchCloudBackups { cloudBackups = it }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        // ---- Security & Vault Card (IndexingCardActionButtonGrid style) ----
        item {
            val vaultStatus = when {
                !isPasswordConfigured -> "Not set"
                isVaultUnlocked -> "Unlocked"
                else -> "Locked"
            }
            SettingsSectionCard(title = "Vault Security", status = vaultStatus) {
                val actions = buildList {
                    if (isPasswordConfigured && isVaultUnlocked) {
                        add(
                            TelegramSettingsAction(
                                label = "Lock",
                                leadingIcon = Icons.Outlined.Lock,
                                onClick = {
                                    repository.sessionVault.lock()
                                    onMessage("Vault locked")
                                }
                            )
                        )
                    } else {
                        add(
                            TelegramSettingsAction(
                                label = if (isPasswordConfigured) "Unlock" else "Set Password",
                                selected = true,
                                leadingIcon = Icons.Outlined.LockOpen,
                                onClick = { showPasswordDialog = true }
                            )
                        )
                    }
                    if (isPasswordConfigured && TelegramBiometricHelper.canAuthenticate(context)) {
                        add(
                            TelegramSettingsAction(
                                label = "Biometrics",
                                selected = biometricEnabled,
                                leadingIcon = Icons.Outlined.Fingerprint,
                                onClick = {
                                    val next = !biometricEnabled
                                    biometricEnabled = next
                                    repository.secureStore.setBiometricEnabled(next)
                                }
                            )
                        )
                        if (biometricEnabled && !isVaultUnlocked) {
                            add(
                                TelegramSettingsAction(
                                    label = "Bio Unlock",
                                    leadingIcon = Icons.Outlined.Fingerprint,
                                    onClick = {
                                        val activity = context.findFragmentActivity()
                                        if (activity != null) {
                                            TelegramBiometricHelper.authenticate(
                                                activity = activity,
                                                onSuccess = {
                                                    val pwd = repository.masterPassword.getStoredPasswordForBiometric()
                                                    if (!pwd.isNullOrEmpty()) {
                                                        repository.sessionVault.unlock(pwd)
                                                        onMessage("Vault unlocked")
                                                    }
                                                },
                                                onError = onMessage
                                            )
                                        } else {
                                            onMessage("Biometric prompt unavailable in this context")
                                        }
                                    }
                                )
                            )
                        }
                    }
                }
                TelegramSettingsActionGrid(actions = actions)
            }
        }

        // ---- Auto Backup Card (uniform pill layout matching Manifest & Downloads) ----
        item {
            val destName = remember(backupDestinationChatId, channelFolders) {
                if (backupDestinationChatId == 0L) {
                    "Saved Messages"
                } else {
                    channelFolders.firstOrNull { it.telegramChatId == backupDestinationChatId }?.name
                        ?: "Saved Messages"
                }
            }
            val lastBackupStatus = remember(lastBackupTime) {
                if (lastBackupTime > 0L) {
                    SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(lastBackupTime))
                } else null
            }
            SettingsSectionCard(title = "Auto Backup", status = lastBackupStatus) {
                TelegramSettingsActionGrid(
                    actions = listOf(
                        TelegramSettingsAction(
                            label = "Auto Sync",
                            selected = autoBackupEnabled,
                            leadingIcon = Icons.Outlined.Refresh,
                            onClick = { repository.setAutoBackupEnabled(!autoBackupEnabled) }
                        ),
                        TelegramSettingsAction(
                            label = "Wi-Fi Only",
                            selected = backupWifiOnly,
                            leadingIcon = Icons.Outlined.Storage,
                            onClick = { repository.setBackupWifiOnly(!backupWifiOnly) }
                        ),
                        TelegramSettingsAction(
                            label = "Free Space",
                            selected = freeUpAfterUpload,
                            leadingIcon = Icons.Outlined.CleaningServices,
                            onClick = { repository.setFreeUpSpaceAfterUpload(!freeUpAfterUpload) }
                        ),
                        TelegramSettingsAction(
                            label = destName,
                            leadingIcon = Icons.Outlined.Folder,
                            onClick = { showBackupDestDialog = true }
                        ),
                        TelegramSettingsAction(
                            label = "Add Folder",
                            leadingIcon = Icons.Outlined.Add,
                            onClick = onPickBackupFolder
                        ),
                        TelegramSettingsAction(
                            label = "Backup Now",
                            leadingIcon = Icons.Outlined.Archive,
                            onClick = {
                                if (backupFolders.isEmpty()) {
                                    onMessage("Add at least one folder first")
                                } else {
                                    repository.triggerManualBackup()
                                    onMessage("Backup started")
                                }
                            }
                        ),
                        TelegramSettingsAction(
                            label = "Whole Phone",
                            selected = true,
                            leadingIcon = Icons.Outlined.Storage,
                            onClick = {
                                repository.triggerFullPhoneBackup()
                                onMessage("Whole-phone backup queued")
                            }
                        )
                    )
                )

                if (backupFolders.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    backupFolders.forEach { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = folder,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                modifier = Modifier
                                    .weight(1f)
                                    .basicMarquee(iterations = Int.MAX_VALUE)
                            )
                            IconButton(
                                onClick = { repository.removeBackupFolder(folder) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = "Remove", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // ---- Uploads & Rclone Mirror Card ----
        item {
            val mirrorLabel = remember(rcloneMirrorRemote, rcloneMirrorPath) {
                if (rcloneMirrorRemote.isBlank()) {
                    "Not set"
                } else if (rcloneMirrorPath.isBlank()) {
                    "$rcloneMirrorRemote:"
                } else {
                    "$rcloneMirrorRemote:$rcloneMirrorPath"
                }
            }
            SettingsSectionCard(title = "Uploads & Mirror", status = uploadMode.label) {
                FileToolScrollableChoicePillRow(
                    options = TelegramUploadMode.entries,
                    selectedOption = uploadMode,
                    labelFor = { it.label },
                    onSelect = { mode ->
                        repository.setUploadMode(mode)
                        onMessage(
                            if (mode == TelegramUploadMode.ORIGINAL) {
                                "Upload mode: Original (Document, preserves EXIF)"
                            } else {
                                "Upload mode: Compressed Media (fast inline preview)"
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                FileToolScrollableChoicePillRow(
                    options = TelegramSplitThresholdMode.entries,
                    selectedOption = splitThresholdMode,
                    labelFor = { "Split ${it.label}" },
                    onSelect = { mode ->
                        repository.setSplitThresholdMode(mode)
                        onMessage("Split limit: ${mode.label}")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                TelegramSettingsActionGrid(
                    actions = listOf(
                        TelegramSettingsAction(
                            label = "Encrypt Uploads",
                            selected = defaultEncryptOnUpload,
                            leadingIcon = if (defaultEncryptOnUpload) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                            onClick = {
                                val next = !defaultEncryptOnUpload
                                if (next && !isVaultUnlocked) {
                                    showPasswordDialog = true
                                    onMessage("Unlock Vault to encrypt uploads")
                                } else {
                                    repository.setDefaultEncryptOnUpload(next)
                                    onMessage(if (next) "Encrypt on upload enabled" else "Encrypt on upload disabled")
                                }
                            }
                        ),
                        TelegramSettingsAction(
                            label = if (rcloneMirrorRemote.isBlank()) "Mirror Remote" else mirrorLabel,
                            leadingIcon = Icons.Outlined.Storage,
                            onClick = { showRcloneMirrorDialog = true }
                        ),
                        TelegramSettingsAction(
                            label = "Auto Mirror",
                            selected = rcloneMirrorEnabled,
                            leadingIcon = Icons.Outlined.Refresh,
                            onClick = {
                                if (rcloneMirrorRemote.isBlank()) {
                                    showRcloneMirrorDialog = true
                                } else {
                                    val next = !rcloneMirrorEnabled
                                    repository.setRcloneMirrorEnabled(next)
                                    onMessage(if (next) "Auto-mirror to $mirrorLabel enabled" else "Auto-mirror disabled")
                                }
                            }
                        )
                    )
                )
            }
        }

        // ---- Cloud Storage Analytics Card ----
        item {
            SettingsSectionCard(title = "Cloud Storage") {
                Text(
                    text = TelegramDriveFileUtils.formatSize(totalCloudUsed),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (typeStats.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        typeStats.forEach { stat ->
                            val ratio = if (totalCloudUsed > 0L) {
                                (stat.totalSize.toFloat() / totalCloudUsed.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${stat.category} (${stat.count})",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                    Text(
                                        text = TelegramDriveFileUtils.formatSize(stat.totalSize),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { ratio },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---- Scoped Cache Management Card ----
        item {
            SettingsSectionCard(title = "Cache") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Telegram Drive cache", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = TelegramDriveFileUtils.formatSize(scopedCacheBytes),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
                Text(
                    text = "Thumbnails ${TelegramDriveFileUtils.formatSize(cacheStats.thumbnails)} · Media ${TelegramDriveFileUtils.formatSize(cacheStats.mediaAndFiles)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Auto-load thumbnails", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = autoThumbnails,
                        onCheckedChange = { repository.setThumbnailAutoDownload(it) }
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text("Size limit", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                val currentSizeLabel = TelegramDriveRepository.CACHE_SIZE_OPTIONS
                    .firstOrNull { it.first == cacheSizeLimit }?.second
                    ?: TelegramDriveRepository.CACHE_SIZE_OPTIONS.first().second
                FileToolScrollableChoicePillRow(
                    options = TelegramDriveRepository.CACHE_SIZE_OPTIONS.map { it.second },
                    selectedOption = currentSizeLabel,
                    labelFor = { it },
                    onSelect = { label ->
                        TelegramDriveRepository.CACHE_SIZE_OPTIONS.firstOrNull { it.second == label }
                            ?.let { repository.setCacheSizeLimit(it.first) }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))
                Text("Retention", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                val currentAgeLabel = TelegramDriveRepository.CACHE_AGE_OPTIONS
                    .firstOrNull { it.first == cacheAgeLimit }?.second
                    ?: TelegramDriveRepository.CACHE_AGE_OPTIONS.first().second
                FileToolScrollableChoicePillRow(
                    options = TelegramDriveRepository.CACHE_AGE_OPTIONS.map { it.second },
                    selectedOption = currentAgeLabel,
                    labelFor = { it },
                    onSelect = { label ->
                        TelegramDriveRepository.CACHE_AGE_OPTIONS.firstOrNull { it.second == label }
                            ?.let { repository.setCacheAgeLimit(it.first) }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(12.dp))
                TelegramSettingsActionGrid(
                    actions = listOf(
                        TelegramSettingsAction(
                            label = "Clear Thumbnails",
                            leadingIcon = Icons.Outlined.CleaningServices,
                            onClick = {
                                repository.clearScopedCache(clearThumbnails = true, clearMedia = false) {
                                    cacheStats = it
                                    onMessage("Thumbnails cleared")
                                }
                            }
                        ),
                        TelegramSettingsAction(
                            label = "Clear Media",
                            leadingIcon = Icons.Outlined.CleaningServices,
                            onClick = {
                                repository.clearScopedCache(clearThumbnails = false, clearMedia = true) {
                                    cacheStats = it
                                    onMessage("Media cache cleared")
                                }
                            }
                        ),
                        TelegramSettingsAction(
                            label = "Clear All",
                            isDestructive = true,
                            leadingIcon = Icons.Outlined.DeleteSweep,
                            onClick = {
                                repository.clearScopedCache(clearThumbnails = true, clearMedia = true) {
                                    cacheStats = it
                                    onMessage("Telegram Drive cache cleared")
                                }
                            }
                        )
                    )
                )
            }
        }

        // ---- Manifest & Downloads Card ----
        item {
            SettingsSectionCard(title = "Manifest & Downloads") {
                TelegramSettingsActionGrid(
                    actions = listOf(
                        TelegramSettingsAction(
                            label = "Download Folder",
                            leadingIcon = Icons.Outlined.Folder,
                            onClick = onPickDownloadFolder
                        ),
                        TelegramSettingsAction(
                            label = "Cloud Backup",
                            leadingIcon = Icons.Outlined.Archive,
                            onClick = {
                                repository.createManualCloudBackup { ok ->
                                    onMessage(if (ok) "Manifest backed up" else "Backup failed")
                                    if (ok) repository.fetchCloudBackups { cloudBackups = it }
                                }
                            }
                        ),
                        TelegramSettingsAction(
                            label = "Export JSON",
                            leadingIcon = Icons.Outlined.Share,
                            onClick = onExportManifest
                        ),
                        TelegramSettingsAction(
                            label = "Import JSON",
                            leadingIcon = Icons.Outlined.Restore,
                            onClick = onImportManifest
                        ),
                        TelegramSettingsAction(
                            label = "Watched Folders",
                            leadingIcon = Icons.Outlined.Folder,
                            onClick = onOpenWatchedFolders
                        )
                    )
                )

                if (cloudBackups.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    val fmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()) }
                    cloudBackups.forEach { backup ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(fmt.format(Date(backup.dateMillis)), style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "${backup.folderCount} virtual folders",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = {
                                    repository.restoreManifestFromMessage(backup.messageId) { ok ->
                                        onMessage(if (ok) "Manifest restored" else "Restore failed")
                                    }
                                }
                            ) {
                                Icon(Icons.Outlined.Restore, contentDescription = "Restore")
                            }
                        }
                    }
                }
            }
        }

        // ---- Accounts Card ----
        item {
            SettingsSectionCard(title = "Accounts") {
                if (accounts.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        accounts.forEach { account ->
                            val isActive = account.id == activeAccountId
                            Surface(
                                onClick = {
                                    if (!isActive) onSwitchAccount(account.id)
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.inverseSurface
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                contentColor = if (isActive) {
                                    MaterialTheme.colorScheme.inverseOnSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    TelegramAccountAvatar(
                                        photoPath = account.profilePhotoPath,
                                        label = account.label,
                                        size = 34.dp,
                                        inverted = isActive
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = account.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                        )
                                        val subtitle = account.secondaryLabel
                                            ?: if (account.isAuthorized) "Signed in" else "Pending sign-in"
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isActive) {
                                                MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.78f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1
                                        )
                                    }
                                    if (isActive) {
                                        Icon(
                                            imageVector = Icons.Outlined.Check,
                                            contentDescription = "Active",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                TelegramSettingsActionGrid(
                    actions = listOf(
                        TelegramSettingsAction(
                            label = "Add Account",
                            selected = true,
                            leadingIcon = Icons.Outlined.Add,
                            onClick = onAddAccount
                        ),
                        TelegramSettingsAction(
                            label = "Sign Out",
                            isDestructive = true,
                            leadingIcon = Icons.Outlined.Close,
                            onClick = { showLogoutDialog = true }
                        ),
                        TelegramSettingsAction(
                            label = "Reset API",
                            isDestructive = true,
                            leadingIcon = Icons.Outlined.DeleteOutline,
                            onClick = {
                                repository.clearApiCredentials()
                                onMessage("API credentials cleared")
                            }
                        )
                    )
                )
            }
        }
        }
        CollectionBackToTopButton(
            visible = showBackToTop,
            onClick = { coroutineScope.launch { listState.scrollToItem(0) } },
            bottomPadding = 96.dp
        )
    }

    if (showPasswordDialog) {
        MasterPasswordDialog(
            isSettingNew = !isPasswordConfigured,
            onDismiss = { showPasswordDialog = false },
            onConfirm = { pwd ->
                if (!isPasswordConfigured) {
                    runCatching {
                        repository.masterPassword.setPassword(pwd)
                        repository.sessionVault.unlock(pwd)
                        isPasswordConfigured = true
                        showPasswordDialog = false
                        onMessage("Master password saved")
                    }.onFailure { onMessage(it.message ?: "Invalid password") }
                } else {
                    if (repository.masterPassword.verifyPassword(pwd)) {
                        repository.sessionVault.unlock(pwd)
                        showPasswordDialog = false
                        onMessage("Vault unlocked")
                    } else {
                        onMessage("Incorrect master password")
                    }
                }
            }
        )
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Sign Out") },
            text = { Text("Sign out of this account?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        repository.logout()
                    }
                ) {
                    Text("Sign Out", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showBackupDestDialog) {
        AlertDialog(
            onDismissRequest = { showBackupDestDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Backup Destination") },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item(key = "bk_saved") {
                        val selected = backupDestinationChatId == 0L
                        Surface(
                            onClick = {
                                repository.setBackupDestinationChatId(0L)
                                showBackupDestDialog = false
                                onMessage("Backup destination: Saved Messages")
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("Saved Messages", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    items(channelFolders, key = { "bk_${it.telegramChatId}" }) { folder ->
                        val selected = backupDestinationChatId == folder.telegramChatId
                        Surface(
                            onClick = {
                                repository.setBackupDestinationChatId(folder.telegramChatId)
                                showBackupDestDialog = false
                                onMessage("Backup destination: ${folder.name}")
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (folder.isSecure) Icons.Outlined.Lock else Icons.Outlined.Folder,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = folder.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showBackupDestDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showRcloneMirrorDialog) {
        TelegramRcloneDestinationDialog(
            title = "Rclone Mirror Destination",
            initialRemote = rcloneMirrorRemote,
            initialPath = rcloneMirrorPath,
            allowClear = rcloneMirrorRemote.isNotBlank(),
            onDismiss = { showRcloneMirrorDialog = false },
            onClear = {
                repository.setRcloneMirrorDestination("", "")
                showRcloneMirrorDialog = false
                onMessage("Rclone mirror destination cleared")
            },
            onConfirm = { remote, path ->
                repository.setRcloneMirrorDestination(remote, path)
                showRcloneMirrorDialog = false
                val target = if (path.isBlank()) "$remote:" else "$remote:$path"
                onMessage("Mirror destination set to $target")
            }
        )
    }
}

@Composable
internal fun TelegramRcloneDestinationDialog(
    title: String,
    initialRemote: String = "",
    initialPath: String = "",
    confirmLabel: String = "Save",
    allowClear: Boolean = false,
    onDismiss: () -> Unit,
    onClear: (() -> Unit)? = null,
    onConfirm: (remoteName: String, remotePath: String) -> Unit
) {
    val context = LocalContext.current
    var remotes by remember { mutableStateOf<List<RcloneRemote>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedRemote by remember { mutableStateOf(initialRemote) }
    var remotePath by remember { mutableStateOf(initialPath) }

    LaunchedEffect(Unit) {
        isLoading = true
        remotes = RcloneEngine.listRemotes(context).getOrDefault(emptyList())
        if (selectedRemote.isBlank() && remotes.isNotEmpty()) {
            selectedRemote = remotes.first().name
        }
        isLoading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    isLoading -> {
                        Text(
                            text = "Loading…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    remotes.isEmpty() -> {
                        Text(
                            text = "No remotes",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(remotes, key = { it.name }) { remote ->
                                val isSel = selectedRemote.equals(remote.name, ignoreCase = true)
                                Surface(
                                    onClick = { selectedRemote = remote.name },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isSel) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = if (isSel) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Outlined.Storage, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = remote.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            Text(
                                                text = remote.type,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isSel) {
                                                    MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.78f)
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                maxLines = 1
                                            )
                                        }
                                        if (isSel) {
                                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                        EmreTextField(
                            value = remotePath,
                            onValueChange = { remotePath = it },
                            label = { Text("Subfolder") },
                            placeholder = { Text("TelegramDrive") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (remotes.isNotEmpty() && selectedRemote.isNotBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    onClick = { onConfirm(selectedRemote, remotePath.trim()) }
                ) {
                    Text(
                        text = confirmLabel,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (allowClear && onClear != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.error,
                        onClick = onClear
                    ) {
                        Text(
                            text = "Clear",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                        )
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    onClick = onDismiss
                ) {
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }
    )
}

@Composable
private fun MasterPasswordDialog(
    isSettingNew: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(if (isSettingNew) "Set Master Password" else "Unlock Vault") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EmreTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (isSettingNew) {
                    EmreTextField(
                        value = confirm,
                        onValueChange = { confirm = it },
                        label = { Text("Confirm Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            val valid = password.length >= 4 && (!isSettingNew || password == confirm)
            TextButton(enabled = valid, onClick = { onConfirm(password) }) {
                Text(if (isSettingNew) "Save" else "Unlock")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun SettingsSectionCard(
    title: String,
    status: String? = null,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                if (!status.isNullOrBlank()) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

private data class TelegramSettingsAction(
    val label: String,
    val onClick: () -> Unit,
    val selected: Boolean = false,
    val isDestructive: Boolean = false,
    val leadingIcon: ImageVector? = null,
    val enabled: Boolean = true
)

@Composable
private fun TelegramSettingsActionGrid(
    actions: List<TelegramSettingsAction>,
    columns: Int = 2,
    modifier: Modifier = Modifier
) {
    if (actions.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        actions.chunked(columns.coerceAtLeast(1)).forEach { rowActions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowActions.forEach { action ->
                    TelegramSettingsActionButton(
                        label = action.label,
                        onClick = action.onClick,
                        selected = action.selected,
                        isDestructive = action.isDestructive,
                        leadingIcon = action.leadingIcon,
                        enabled = action.enabled,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun TelegramSettingsActionButton(
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    isDestructive: Boolean = false,
    leadingIcon: ImageVector? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val containerColor = when {
        selected -> MaterialTheme.colorScheme.inverseSurface
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        selected -> MaterialTheme.colorScheme.inverseOnSurface
        isDestructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        !enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
        selected -> MaterialTheme.colorScheme.inverseSurface
        isDestructive -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.height(40.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                ),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

@Composable
internal fun MonochromePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.inverseSurface
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.inverseOnSurface
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentColor
                ),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
            )
        }
    }
}

private fun Context.findFragmentActivity(): FragmentActivity? {
    var ctx = this
    while (ctx is android.content.ContextWrapper) {
        if (ctx is FragmentActivity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
