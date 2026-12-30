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
    onMessage: (String) -> Unit
) {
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
    var showPasswordDialog by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showBackupDestDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        repository.getScopedCacheStats { cacheStats = it }
        repository.fetchCloudBackups { cloudBackups = it }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ---- Security & Vault Card ----
        item {
            SettingsSectionCard(title = "Vault Security") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (isVaultUnlocked) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                        Column {
                            Text(
                                text = when {
                                    !isPasswordConfigured -> "Master Password"
                                    isVaultUnlocked -> "Vault Unlocked"
                                    else -> "Vault Locked"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (isPasswordConfigured) "AES-256-GCM active" else "Not configured",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isPasswordConfigured && isVaultUnlocked) {
                            MonochromePill(
                                label = "Lock",
                                selected = false,
                                onClick = {
                                    repository.sessionVault.lock()
                                    onMessage("Vault locked")
                                }
                            )
                        } else {
                            MonochromePill(
                                label = if (isPasswordConfigured) "Unlock" else "Set",
                                selected = true,
                                onClick = { showPasswordDialog = true }
                            )
                        }
                    }
                }

                if (isPasswordConfigured && TelegramBiometricHelper.canAuthenticate(context)) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Outlined.Fingerprint, contentDescription = null)
                            Text("Biometric unlock", style = MaterialTheme.typography.bodyMedium)
                        }
                        Switch(
                            checked = biometricEnabled,
                            onCheckedChange = { checked ->
                                biometricEnabled = checked
                                repository.secureStore.setBiometricEnabled(checked)
                            }
                        )
                    }

                    if (biometricEnabled && !isVaultUnlocked) {
                        Spacer(Modifier.height(8.dp))
                        MonochromePill(
                            label = "Unlock with Biometrics",
                            selected = false,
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
                    }
                }
            }
        }

        // ---- Auto Backup Card ----
        item {
            SettingsSectionCard(title = "Auto Backup") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Periodic sync", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = autoBackupEnabled,
                        onCheckedChange = { repository.setAutoBackupEnabled(it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Wi-Fi only", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = backupWifiOnly,
                        onCheckedChange = { repository.setBackupWifiOnly(it) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Free up space after upload", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = freeUpAfterUpload,
                        onCheckedChange = { repository.setFreeUpSpaceAfterUpload(it) }
                    )
                }

                Spacer(Modifier.height(6.dp))
                val destName = remember(backupDestinationChatId, channelFolders) {
                    if (backupDestinationChatId == 0L) {
                        "Saved Messages"
                    } else {
                        channelFolders.firstOrNull { it.telegramChatId == backupDestinationChatId }?.name
                            ?: "Saved Messages"
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Destination", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = destName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                        )
                    }
                    MonochromePill(
                        label = "Change",
                        selected = false,
                        onClick = { showBackupDestDialog = true }
                    )
                }

                if (lastBackupTime > 0L) {
                    val fmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }
                    Text(
                        text = "Last backup: ${fmt.format(Date(lastBackupTime))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (backupFolders.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        backupFolders.forEach { folder ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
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

                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MonochromePill(label = "Add Folder", selected = false, onClick = onPickBackupFolder)
                    MonochromePill(
                        label = "Backup Now",
                        selected = false,
                        onClick = {
                            if (backupFolders.isEmpty()) {
                                onMessage("Add at least one folder first")
                            } else {
                                repository.triggerManualBackup()
                                onMessage("Backup started")
                            }
                        }
                    )
                    MonochromePill(
                        label = "Backup Whole Phone",
                        selected = true,
                        onClick = {
                            repository.triggerFullPhoneBackup()
                            onMessage("Whole-phone backup queued")
                        }
                    )
                }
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MonochromePill(
                        label = "Clear Thumbnails",
                        selected = false,
                        onClick = {
                            repository.clearScopedCache(clearThumbnails = true, clearMedia = false) {
                                cacheStats = it
                                onMessage("Thumbnails cleared")
                            }
                        }
                    )
                    MonochromePill(
                        label = "Clear Media",
                        selected = false,
                        onClick = {
                            repository.clearScopedCache(clearThumbnails = false, clearMedia = true) {
                                cacheStats = it
                                onMessage("Media cache cleared")
                            }
                        }
                    )
                    MonochromePill(
                        label = "Clear All",
                        selected = false,
                        onClick = {
                            repository.clearScopedCache(clearThumbnails = true, clearMedia = true) {
                                cacheStats = it
                                onMessage("Telegram Drive cache cleared")
                            }
                        }
                    )
                }
            }
        }

        // ---- Manifest & Downloads Card ----
        item {
            SettingsSectionCard(title = "Manifest & Downloads") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MonochromePill(label = "Download Folder", selected = false, onClick = onPickDownloadFolder)
                    MonochromePill(
                        label = "Cloud Backup",
                        selected = false,
                        onClick = {
                            repository.createManualCloudBackup { ok ->
                                onMessage(if (ok) "Manifest backed up" else "Backup failed")
                                if (ok) repository.fetchCloudBackups { cloudBackups = it }
                            }
                        }
                    )
                    MonochromePill(label = "Export JSON", selected = false, onClick = onExportManifest)
                    MonochromePill(label = "Import JSON", selected = false, onClick = onImportManifest)
                }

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
                                    Icon(
                                        imageVector = Icons.Outlined.AccountCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp)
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MonochromePill(
                        label = "Add Account",
                        selected = true,
                        onClick = onAddAccount
                    )
                    MonochromePill(
                        label = "Sign Out",
                        selected = false,
                        onClick = { showLogoutDialog = true }
                    )
                    MonochromePill(
                        label = "Reset API",
                        selected = false,
                        onClick = {
                            repository.clearApiCredentials()
                            onMessage("API credentials cleared")
                        }
                    )
                }
            }
        }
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
            text = { Text("Disconnect your Telegram account from Emre Telegram Drive?") },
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
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(10.dp))
            content()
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
    val contentColor = MaterialTheme.colorScheme.onSurface
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        ),
        modifier = modifier.height(40.dp)
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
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

private fun Context.findFragmentActivity(): FragmentActivity? {
    var ctx = this
    while (ctx is android.content.ContextWrapper) {
        if (ctx is FragmentActivity) return ctx
        ctx = ctx.baseContext
    }
    return null
}
