package com.amresalehin.emre.files.telegram
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.ui.EmreTextField
import com.amresalehin.emre.files.explorer.ClipboardOperation
import com.amresalehin.emre.files.explorer.FileClipboard
import com.amresalehin.emre.files.explorer.FileEntry
import com.amresalehin.emre.files.explorer.FileExplorerEngine
import com.amresalehin.emre.files.explorer.FileExplorerHardening
import com.amresalehin.emre.files.explorer.FileOpenStrategy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import com.amresalehin.emre.files.explorer.FileGroupBy
import com.amresalehin.emre.files.explorer.FileSortAndViewSheet
import com.amresalehin.emre.files.explorer.FileSortField
import com.amresalehin.emre.files.explorer.FileSortOrder
import com.amresalehin.emre.files.explorer.FileViewMode
import com.amresalehin.emre.gallery.home.FastScrollSection
import com.amresalehin.emre.gallery.home.HomeFastGridScrollbar
import com.amresalehin.emre.gallery.home.HomeFastScrollbar
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.files.explorer.FileViewerMode
import com.amresalehin.emre.gallery.home.rememberGalleryFlingBehavior
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import androidx.compose.material.icons.outlined.DeleteOutline
import com.amresalehin.emre.gallery.albums.CatalogueSelectionAction
import com.amresalehin.emre.gallery.albums.CollectionSelectionActionBar
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import com.amresalehin.emre.gallery.home.GroupSelectAllCheckbox
import com.amresalehin.emre.gallery.albums.CollectionBackToTopButton
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import com.amresalehin.emre.core.catalog.RandomSortOrder
import com.amresalehin.emre.gallery.home.HomeViewOptionsBottomSheet

@Composable
internal fun TelegramCreateFolderDialog(
    mode: String,
    currentChatId: Long?,
    currentVirtualParentId: String,
    repository: TelegramDriveRepository,
    scope: CoroutineScope,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var folderName by remember(mode) { mutableStateOf("") }
    val title = when (mode) {
        "secure" -> "New Secure Folder"
        "channel" -> "New Channel Folder"
        else -> "New Virtual Folder"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(title) },
        text = {
            EmreTextField(
                value = folderName,
                onValueChange = { folderName = it },
                label = { Text("Folder name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = folderName.isNotBlank(),
                onClick = {
                    when (mode) {
                        "channel" -> repository.createChannelFolder(folderName) {
                            scope.launch(Dispatchers.Main) { onMessage(it) }
                        }
                        "secure" -> repository.createSecureChannelFolder(folderName) {
                            scope.launch(Dispatchers.Main) { onMessage(it) }
                        }
                        else -> {
                            val parent = if (currentVirtualParentId != "0") {
                                currentVirtualParentId
                            } else {
                                currentChatId?.toString() ?: "0"
                            }
                            repository.createVirtualFolder(folderName, parentId = parent)
                            onMessage("Folder created")
                        }
                    }
                    onDismiss()
                }
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun TelegramRenameItemDialog(
    target: TelegramDriveItem,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var newName by remember(target) { mutableStateOf(target.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Rename") },
        text = {
            EmreTextField(
                value = newName,
                onValueChange = { newName = it },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = newName.isNotBlank(),
                onClick = { onSave(newName) }
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun TelegramForwardPhoneDialog(
    target: TelegramDriveItem.File,
    repository: TelegramDriveRepository,
    scope: CoroutineScope,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var phone by remember(target) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Forward via Telegram") },
        text = {
            EmreTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text("Recipient phone (+country code)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                enabled = phone.trim().length >= 6,
                onClick = {
                    repository.shareFileToPhone(phone, target.id, target.parentChatId) { ok, err ->
                        scope.launch(Dispatchers.Main) {
                            onMessage(if (ok) "Forwarded ${target.name}" else (err ?: "Forward failed"))
                        }
                    }
                    onDismiss()
                }
            ) { Text("Send") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun TelegramDeleteConfirmDialog(
    targets: List<TelegramDriveItem>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Delete Permanently") },
        text = {
            Text(
                if (targets.size == 1) {
                    "Delete \"${targets.first().name}\" from Telegram?"
                } else {
                    "Delete ${targets.size} items from Telegram?"
                }
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun TelegramAutoOrganizeDialog(
    repository: TelegramDriveRepository,
    scope: CoroutineScope,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Auto-Organize Saved Messages") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MoveDestinationRow(
                    title = "By Year / Month",
                    subtitle = "Sort loose files into 2026 / December folders",
                    isSecure = false,
                    onClick = {
                        onDismiss()
                        repository.autoOrganizeSavedMessages(TelegramAutoOrganizeMode.BY_YEAR_MONTH) { res ->
                            scope.launch(Dispatchers.Main) {
                                onMessage(
                                    if (res.movedCount == 0) "No loose files to organize"
                                    else "Organized ${res.movedCount} files into ${res.createdFoldersCount} virtual folder(s)"
                                )
                            }
                        }
                    }
                )
                MoveDestinationRow(
                    title = "By Category",
                    subtitle = "Photos, Videos, PDFs, Audio, Archives, Documents",
                    isSecure = false,
                    onClick = {
                        onDismiss()
                        repository.autoOrganizeSavedMessages(TelegramAutoOrganizeMode.BY_CATEGORY) { res ->
                            scope.launch(Dispatchers.Main) {
                                onMessage(
                                    if (res.movedCount == 0) "No loose files to organize"
                                    else "Organized ${res.movedCount} files into ${res.createdFoldersCount} virtual folder(s)"
                                )
                            }
                        }
                    }
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun TelegramUploadOptionsDialog(
    activeUploadMode: TelegramUploadMode,
    defaultEncryptOnUpload: Boolean,
    isFolderNode: Boolean,
    currentChatId: Long?,
    currentVirtualParentId: String,
    repository: TelegramDriveRepository,
    onChooseFiles: (TelegramUploadMode, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var dialogMode by remember { mutableStateOf(activeUploadMode) }
    val currentFolderEnc = repository.isFolderEncryptOnUpload(currentChatId, currentVirtualParentId)
    var dialogEncrypt by remember { mutableStateOf(defaultEncryptOnUpload || currentFolderEnc) }
    var dialogFolderEncrypt by remember { mutableStateOf(currentFolderEnc) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("Upload Options") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FileToolScrollableChoicePillRow(
                    options = TelegramUploadMode.entries.toList(),
                    selectedOption = dialogMode,
                    labelFor = { it.label },
                    onSelect = { dialogMode = it },
                    modifier = Modifier.fillMaxWidth()
                )
                Surface(
                    onClick = { dialogEncrypt = !dialogEncrypt },
                    shape = RoundedCornerShape(12.dp),
                    color = if (dialogEncrypt) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (dialogEncrypt) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Encrypt this upload", style = MaterialTheme.typography.bodyMedium)
                        Text(if (dialogEncrypt) "On" else "Off", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (isFolderNode && (currentChatId != null || currentVirtualParentId != "0")) {
                    Surface(
                        onClick = {
                            dialogFolderEncrypt = !dialogFolderEncrypt
                            repository.setFolderEncryptOnUpload(
                                chatId = if (currentVirtualParentId == "0") currentChatId else null,
                                virtualFolderId = currentVirtualParentId.takeIf { it != "0" },
                                enabled = dialogFolderEncrypt
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (dialogFolderEncrypt) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (dialogFolderEncrypt) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Always encrypt this folder", style = MaterialTheme.typography.bodyMedium)
                            Text(if (dialogFolderEncrypt) "On" else "Off", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onChooseFiles(dialogMode, dialogEncrypt) }) {
                Text("Choose Files")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun TelegramAccountSwitcherSheet(
    accounts: List<TelegramAccountProfile>,
    activeAccountId: String,
    onSwitchAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Telegram Accounts",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            accounts.forEach { account ->
                val isActive = account.id == activeAccountId
                Surface(
                    onClick = {
                        onDismiss()
                        if (!isActive) onSwitchAccount(account.id)
                    },
                    shape = RoundedCornerShape(14.dp),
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
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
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
                                ?: if (account.isAuthorized) "Signed in" else "Sign-in incomplete"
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
            Spacer(Modifier.height(2.dp))
            TelegramPrimaryPillButton(
                label = "Add Account",
                onClick = {
                    onDismiss()
                    onAddAccount()
                },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}
