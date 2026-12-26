package com.amresalehin.emregallery.core.ui

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.amresalehin.emregallery.core.storage.LockedVaultManager
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.preferences.PreferencesRepository
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.intelligence.ocr.OcrResultStore
import com.amresalehin.emregallery.intelligence.ocr.OcrSearchIndex
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import com.amresalehin.emregallery.core.media.hasAllFilesAccess
import com.amresalehin.emregallery.core.preferences.shareMultipleMediaItems

/**
 * Encapsulates device-level media mutations (MediaStore trash/restore/delete,
 * Locked Vault transfers, archive/album mutations, and system share sheets)
 * along with ActivityResult IntentSender launchers.
 */
@Stable
class MediaActionsController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: PreferencesRepository,
    private val lockedVaultManager: LockedVaultManager,
    private val snackbarHostState: SnackbarHostState,
    private val mediaProvider: () -> List<MediaItem>,
    private val onRefreshMedia: () -> Unit,
    private val onRefreshVault: () -> Unit,
    private val permanentDeleteLauncher: ActivityResultLauncher<IntentSenderRequest>,
    private val restoreLauncher: ActivityResultLauncher<IntentSenderRequest>,
    private val trashLauncher: ActivityResultLauncher<IntentSenderRequest>,
    private val vaultDeleteSourceLauncher: ActivityResultLauncher<IntentSenderRequest>,
    private val onSetPendingPermanentDelete: (List<String>) -> Unit,
    private val onSetPendingRestore: (List<String>) -> Unit,
    private val onSetPendingTrash: (List<String>) -> Unit,
    private val onSetPendingVaultSourceDelete: (PendingVaultSourceDelete?) -> Unit
) {
    fun permanentlyDelete(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val itemUris = items.map { it.uri }.distinct()
        if (hasAllFilesAccess()) {
            scope.launch {
                val deleted = withContext(Dispatchers.IO) {
                    itemUris.filter { uri ->
                        runCatching { context.contentResolver.delete(Uri.parse(uri), null, null) > 0 }.getOrDefault(false)
                    }
                }
                if (deleted.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        cleanupDeletedMediaIndexes(context, deleted)
                    }
                    prefs.removePermanently(deleted)
                    onRefreshMedia()
                    snackbarHostState.showSnackbar(
                        message = "${deleted.size} ${if (deleted.size == 1) "item" else "items"} permanently deleted",
                        duration = SnackbarDuration.Short
                    )
                } else {
                    snackbarHostState.showSnackbar("Permission denied: could not delete files")
                }
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val requestLaunched = runCatching {
                val request = MediaStore.createDeleteRequest(
                    context.contentResolver,
                    itemUris.map { Uri.parse(it) }
                )
                onSetPendingPermanentDelete(itemUris)
                permanentDeleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                true
            }.getOrDefault(false)

            if (!requestLaunched) {
                scope.launch {
                    snackbarHostState.showSnackbar("Permission denied: could not request deletion")
                }
            }
        } else {
            scope.launch {
                val deleted = withContext(Dispatchers.IO) {
                    itemUris.filter { uri ->
                        runCatching { context.contentResolver.delete(Uri.parse(uri), null, null) > 0 }.getOrDefault(false)
                    }
                }
                if (deleted.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        cleanupDeletedMediaIndexes(context, deleted)
                    }
                    prefs.removePermanently(deleted)
                    onRefreshMedia()
                    snackbarHostState.showSnackbar(
                        message = "${deleted.size} ${if (deleted.size == 1) "item" else "items"} deleted",
                        duration = SnackbarDuration.Short
                    )
                } else {
                    snackbarHostState.showSnackbar("Permission denied: could not delete file")
                }
            }
        }
    }

    fun restoreFromDeviceTrash(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val uris = items.map { it.uri }.distinct()
        if (hasAllFilesAccess()) {
            scope.launch {
                val restoredUris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val cv = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_TRASHED, 0)
                    }
                    withContext(Dispatchers.IO) {
                        uris.filter { u ->
                            runCatching { context.contentResolver.update(Uri.parse(u), cv, null, null) > 0 }
                                .getOrDefault(false)
                        }.toSet()
                    }
                } else {
                    uris.toSet()
                }
                if (restoredUris.isNotEmpty()) {
                    prefs.setInBinBatch(restoredUris, false)
                }
                onRefreshMedia()
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val requestLaunched = runCatching {
                val request = MediaStore.createTrashRequest(
                    context.contentResolver,
                    uris.map { Uri.parse(it) },
                    false
                )
                onSetPendingRestore(uris)
                restoreLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                true
            }.getOrDefault(false)

            if (!requestLaunched) {
                onRefreshMedia()
            }
        } else {
            scope.launch {
                prefs.setInBinBatch(uris.toSet(), false)
                onRefreshMedia()
            }
        }
    }

    fun moveToDeviceTrash(items: List<MediaItem>) {
        if (items.isEmpty()) return
        val uris = items.map { it.uri }.distinct()
        if (hasAllFilesAccess()) {
            scope.launch {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val cv = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_TRASHED, 1)
                    }
                    withContext(Dispatchers.IO) {
                        uris.forEach { u ->
                            runCatching { context.contentResolver.update(Uri.parse(u), cv, null, null) }
                        }
                    }
                }
                prefs.setInBinBatch(uris.toSet(), true)
                prefs.setHiddenBatch(uris.toSet(), false)
                onRefreshMedia()
                val res = snackbarHostState.showSnackbar(
                    message = if (uris.size == 1) "Moved to Bin" else "${uris.size} items moved to Bin",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    restoreFromDeviceTrash(items)
                }
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val requestLaunched = runCatching {
                val request = MediaStore.createTrashRequest(
                    context.contentResolver,
                    uris.map { Uri.parse(it) },
                    true
                )
                onSetPendingTrash(uris)
                trashLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                true
            }.getOrDefault(false)

            if (!requestLaunched) {
                scope.launch {
                    snackbarHostState.showSnackbar("Cannot move to Bin: permission required")
                }
            }
        } else {
            scope.launch {
                prefs.setInBinBatch(uris.toSet(), true)
                prefs.setHiddenBatch(uris.toSet(), false)
                onRefreshMedia()
                val res = snackbarHostState.showSnackbar(
                    message = if (uris.size == 1) "Moved to Bin" else "${uris.size} items moved to Bin",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    restoreFromDeviceTrash(items)
                }
            }
        }
    }

    fun moveItemsToLocked(
        uris: Set<String>,
        lockedFolderPinHash: String?,
        onRequirePinSetup: () -> Unit
    ) {
        if (uris.isEmpty()) return
        if (lockedFolderPinHash.isNullOrBlank()) {
            onRequirePinSetup()
            return
        }
        scope.launch {
            val itemsToLock = mediaProvider().filter { it.uri in uris }
            if (itemsToLock.isNotEmpty()) {
                val lockResult = withContext(Dispatchers.IO) { lockedVaultManager.lockItemsDetailed(itemsToLock) }
                val lockedList = lockResult.lockedItems
                val lockedIds = lockedList.map { it.id }.toSet()
                val lockedSourceUris = itemsToLock.filter { it.id in lockedIds }.map { it.uri }.toSet()
                if (lockedSourceUris.isEmpty()) {
                    snackbarHostState.showSnackbar("Could not move items to Locked folder", duration = SnackbarDuration.Short)
                    return@launch
                }

                val pendingSet = lockResult.pendingDeleteSourceUris.toSet()
                val pendingIds = itemsToLock.filter { it.uri in pendingSet }.map { it.id }.toSet()
                val pendingLockedItems = lockedList.filter { it.id in pendingIds }
                val completedLockedItems = lockedList.filter { it.id !in pendingIds }
                val completedSourceUris = itemsToLock
                    .filter { it.id in lockedIds && it.uri !in pendingSet }
                    .map { it.uri }
                    .toSet()

                if (completedSourceUris.isNotEmpty()) {
                    prefs.setHiddenBatch(completedSourceUris, true)
                    onRefreshVault()
                    onRefreshMedia()
                }

                if (pendingSet.isNotEmpty()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val requestLaunched = runCatching {
                            val request = MediaStore.createDeleteRequest(
                                context.contentResolver,
                                lockResult.pendingDeleteSourceUris.map { Uri.parse(it) }
                            )
                            onSetPendingVaultSourceDelete(
                                PendingVaultSourceDelete(
                                    lockedItems = pendingLockedItems,
                                    sourceUris = pendingSet
                                )
                            )
                            vaultDeleteSourceLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            true
                        }.getOrDefault(false)
                        if (requestLaunched) return@launch
                    }
                    // Roll back vault copies whose original source files could not be deleted.
                    withContext(Dispatchers.IO) { lockedVaultManager.deletePermanently(pendingLockedItems) }
                    onSetPendingVaultSourceDelete(null)
                    onRefreshVault()
                    if (completedSourceUris.isEmpty()) {
                        snackbarHostState.showSnackbar(
                            "Permission required to remove original files",
                            duration = SnackbarDuration.Short
                        )
                        return@launch
                    }
                }

                val res = snackbarHostState.showSnackbar(
                    message = if (completedSourceUris.size == 1) "Moved to Locked folder" else "${completedSourceUris.size} items moved to Locked folder",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { lockedVaultManager.unlockItems(completedLockedItems) }
                    onRefreshVault()
                    prefs.setHiddenBatch(completedSourceUris, false)
                    onRefreshMedia()
                }
            }
        }
    }

    fun toggleViewerLock(
        item: MediaItem,
        isAlreadyLocked: Boolean,
        lockedFolderPinHash: String?,
        onRequirePinSetup: () -> Unit,
        onNavigateBack: () -> Unit
    ) {
        if (!isAlreadyLocked && lockedFolderPinHash.isNullOrBlank()) {
            onRequirePinSetup()
            return
        }
        scope.launch {
            if (!isAlreadyLocked) {
                val lockResult = withContext(Dispatchers.IO) { lockedVaultManager.lockItemsDetailed(listOf(item)) }
                val lockedList = lockResult.lockedItems
                if (lockedList.isEmpty()) {
                    snackbarHostState.showSnackbar("Could not move item to Locked folder", duration = SnackbarDuration.Short)
                    return@launch
                }
                if (lockResult.pendingDeleteSourceUris.isNotEmpty()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val requestLaunched = runCatching {
                            val request = MediaStore.createDeleteRequest(
                                context.contentResolver,
                                lockResult.pendingDeleteSourceUris.map { Uri.parse(it) }
                            )
                            onSetPendingVaultSourceDelete(
                                PendingVaultSourceDelete(
                                    lockedItems = lockedList,
                                    sourceUris = setOf(item.uri)
                                )
                            )
                            vaultDeleteSourceLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            true
                        }.getOrDefault(false)
                        if (requestLaunched) {
                            onNavigateBack()
                            return@launch
                        }
                    }
                    withContext(Dispatchers.IO) { lockedVaultManager.deletePermanently(lockedList) }
                    onSetPendingVaultSourceDelete(null)
                    onRefreshVault()
                    snackbarHostState.showSnackbar(
                        "Permission required to remove original file",
                        duration = SnackbarDuration.Short
                    )
                    return@launch
                }
                onRefreshVault()
                prefs.setHidden(item.uri, true)
                onRefreshMedia()
                onNavigateBack()
                val res = snackbarHostState.showSnackbar(
                    message = "Moved to Locked folder",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { lockedVaultManager.unlockItems(lockedList) }
                    onRefreshVault()
                    prefs.setHidden(item.uri, false)
                    onRefreshMedia()
                }
            } else {
                val unlockResult = withContext(Dispatchers.IO) { lockedVaultManager.unlockItemsDetailed(listOf(item)) }
                onRefreshVault()
                if (unlockResult.restoredUris.isNotEmpty()) {
                    prefs.setHiddenBatch(unlockResult.originalSourceUris + item.uri, false)
                    onRefreshMedia()
                    onNavigateBack()
                    snackbarHostState.showSnackbar("Restored to gallery", duration = SnackbarDuration.Short)
                } else {
                    onRefreshMedia()
                    snackbarHostState.showSnackbar("Could not restore item from Locked folder", duration = SnackbarDuration.Short)
                }
            }
        }
    }

    fun unlockLockedItem(item: MediaItem) {
        scope.launch {
            val unlockResult = withContext(Dispatchers.IO) { lockedVaultManager.unlockItemsDetailed(listOf(item)) }
            if (unlockResult.restoredUris.isNotEmpty()) {
                prefs.setHiddenBatch(unlockResult.originalSourceUris + item.uri, false)
                onRefreshVault()
                onRefreshMedia()
                snackbarHostState.showSnackbar("Restored to gallery", duration = SnackbarDuration.Short)
            } else {
                onRefreshVault()
                onRefreshMedia()
                snackbarHostState.showSnackbar("Could not restore item from Locked folder", duration = SnackbarDuration.Short)
            }
        }
    }

    fun unlockLockedBatch(uris: Set<String>, targets: List<MediaItem>) {
        scope.launch {
            val unlockResult = withContext(Dispatchers.IO) { lockedVaultManager.unlockItemsDetailed(targets) }
            val restoredCount = unlockResult.restoredUris.size
            if (restoredCount > 0) {
                prefs.setHiddenBatch(unlockResult.originalSourceUris + unlockResult.restoredVaultUris, false)
            }
            onRefreshVault()
            onRefreshMedia()
            val message = when {
                restoredCount == 0 -> "Could not restore items from Locked folder"
                restoredCount == targets.size -> "$restoredCount items restored to gallery"
                else -> "Restored $restoredCount of ${targets.size} items to gallery"
            }
            snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    fun deleteLockedBatchPermanently(uris: Set<String>, targets: List<MediaItem>) {
        scope.launch {
            withContext(Dispatchers.IO) { lockedVaultManager.deletePermanently(targets) }
            prefs.removePermanently(uris)
            onRefreshVault()
            onRefreshMedia()
            snackbarHostState.showSnackbar("${uris.size} items deleted permanently", duration = SnackbarDuration.Short)
        }
    }

    fun toggleViewerArchive(item: MediaItem, willArchive: Boolean) {
        scope.launch {
            prefs.setArchived(item.uri, willArchive)
            val msg = if (willArchive) "Archived" else "Unarchived"
            val res = snackbarHostState.showSnackbar(
                message = msg,
                actionLabel = "Undo",
                duration = SnackbarDuration.Short
            )
            if (res == SnackbarResult.ActionPerformed) {
                prefs.setArchived(item.uri, !willArchive)
            }
        }
    }

    fun addToNamedAlbums(albumNames: Collection<String>, uri: String) {
        scope.launch {
            val cleanNames = albumNames.map { it.trim() }
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase(Locale.ROOT) }
            prefs.ensureAlbumsAndAddMedia(cleanNames, uri)
            if (cleanNames.isNotEmpty()) {
                val message = if (cleanNames.size == 1) {
                    "Added to ${cleanNames.first()}"
                } else {
                    "Added to ${cleanNames.size} collections"
                }
                snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
            }
        }
    }

    fun shareItems(items: List<MediaItem>, stripSensitiveMetadata: Boolean = com.amresalehin.emregallery.studio.metadata.SidecarSyncManager.isScrubOnShareDefault(context)) {
        if (!stripSensitiveMetadata) {
            shareMultipleMediaItems(context, items)
            return
        }
        scope.launch {
            val scrubbed = withContext(Dispatchers.IO) {
                items.map { item ->
                    val scrubbedUri = com.amresalehin.emregallery.studio.metadata.MetadataPrivacyScrubber
                        .createScrubbedShareUri(context, item)
                    if (scrubbedUri != null) item.copy(uri = scrubbedUri.toString()) else item
                }
            }
            shareMultipleMediaItems(context, scrubbed)
        }
    }

    fun showMessage(message: String) {
        scope.launch {
            snackbarHostState.showSnackbar(message)
        }
    }
}

internal fun cleanupDeletedMediaIndexes(context: Context, uris: Collection<String>) {
    if (uris.isEmpty()) return
    runCatching { FaceClusterStore.getInstance(context).deleteMediaCompletely(uris) }
    runCatching { AiMetadataStore.getInstance(context).deleteBatch(uris) }
    runCatching { com.amresalehin.emregallery.studio.metadata.UnifiedMetadataStore.getInstance(context).deleteBatch(uris) }
    runCatching { OcrResultStore.get(context).deleteBatch(uris) }
    runCatching {
        OcrSearchIndex.get(context).deleteBatch(uris)
    }
    runCatching { SemanticEmbeddingStore.getInstance(context).deleteBatch(uris) }
    runCatching { MediaKnowledgeStore.getInstance(context).deleteBatch(uris) }
    runCatching {
        val exifCache = com.amresalehin.emregallery.core.media.ExifMetadataCache(context)
        try {
            exifCache.deleteBatch(uris)
        } finally {
            exifCache.close()
        }
    }
    runCatching {
        val locationCache = com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache(context)
        try {
            locationCache.deleteBatch(uris)
        } finally {
            locationCache.close()
        }
    }
}

data class PendingVaultSourceDelete(
    val lockedItems: List<MediaItem>,
    val sourceUris: Set<String>
)

@Composable
fun rememberMediaActionsController(
    context: Context,
    prefs: PreferencesRepository,
    lockedVaultManager: LockedVaultManager,
    snackbarHostState: SnackbarHostState,
    mediaProvider: () -> List<MediaItem>,
    onRefreshMedia: () -> Unit,
    onRefreshVault: () -> Unit
): MediaActionsController {
    val scope = rememberCoroutineScope()
    var pendingPermanentDeleteUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingRestoreUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingTrashUris by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingVaultSourceDelete by remember { mutableStateOf<PendingVaultSourceDelete?>(null) }

    val permanentDeleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val deletedUris = pendingPermanentDeleteUris
        pendingPermanentDeleteUris = emptyList()
        if (result.resultCode == Activity.RESULT_OK && deletedUris.isNotEmpty()) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    cleanupDeletedMediaIndexes(context, deletedUris)
                }
                prefs.removePermanently(deletedUris)
                onRefreshMedia()
                snackbarHostState.showSnackbar(
                    message = "${deletedUris.size} ${if (deletedUris.size == 1) "item" else "items"} permanently deleted",
                    duration = SnackbarDuration.Short
                )
            }
        } else if (result.resultCode != Activity.RESULT_OK) {
            scope.launch {
                snackbarHostState.showSnackbar("Deletion cancelled")
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uris = pendingRestoreUris
        pendingRestoreUris = emptyList()
        if (result.resultCode == Activity.RESULT_OK && uris.isNotEmpty()) {
            scope.launch {
                prefs.setInBinBatch(uris.toSet(), false)
                onRefreshMedia()
                snackbarHostState.showSnackbar("Restored to gallery", duration = SnackbarDuration.Short)
            }
        }
    }

    // Forward-declared holder so trashLauncher undo callback can invoke restoreFromDeviceTrash.
    var controllerRef by remember { mutableStateOf<MediaActionsController?>(null) }

    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uris = pendingTrashUris
        pendingTrashUris = emptyList()
        if (result.resultCode == Activity.RESULT_OK && uris.isNotEmpty()) {
            scope.launch {
                prefs.setInBinBatch(uris.toSet(), true)
                prefs.setHiddenBatch(uris.toSet(), false)
                onRefreshMedia()
                val res = snackbarHostState.showSnackbar(
                    message = if (uris.size == 1) "Moved to Bin" else "${uris.size} items moved to Bin",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    controllerRef?.restoreFromDeviceTrash(mediaProvider().filter { it.uri in uris })
                }
            }
        }
    }

    val vaultDeleteSourceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val pending = pendingVaultSourceDelete
        pendingVaultSourceDelete = null
        if (pending == null) return@rememberLauncherForActivityResult
        scope.launch {
            if (result.resultCode == Activity.RESULT_OK) {
                prefs.setHiddenBatch(pending.sourceUris, true)
                onRefreshVault()
                onRefreshMedia()
                val res = snackbarHostState.showSnackbar(
                    message = if (pending.sourceUris.size == 1) "Moved to Locked folder" else "${pending.sourceUris.size} items moved to Locked folder",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    withContext(Dispatchers.IO) { lockedVaultManager.unlockItems(pending.lockedItems) }
                    onRefreshVault()
                    prefs.setHiddenBatch(pending.sourceUris, false)
                    onRefreshMedia()
                }
            } else {
                // User denied removing the original file(s); roll back the encrypted vault copies.
                withContext(Dispatchers.IO) { lockedVaultManager.deletePermanently(pending.lockedItems) }
                onRefreshVault()
                onRefreshMedia()
                snackbarHostState.showSnackbar(
                    "Cancelled: original files were not removed",
                    duration = SnackbarDuration.Short
                )
            }
        }
    }

    val controller = remember(context, prefs, lockedVaultManager, snackbarHostState) {
        MediaActionsController(
            context = context,
            scope = scope,
            prefs = prefs,
            lockedVaultManager = lockedVaultManager,
            snackbarHostState = snackbarHostState,
            mediaProvider = mediaProvider,
            onRefreshMedia = onRefreshMedia,
            onRefreshVault = onRefreshVault,
            permanentDeleteLauncher = permanentDeleteLauncher,
            restoreLauncher = restoreLauncher,
            trashLauncher = trashLauncher,
            vaultDeleteSourceLauncher = vaultDeleteSourceLauncher,
            onSetPendingPermanentDelete = { pendingPermanentDeleteUris = it },
            onSetPendingRestore = { pendingRestoreUris = it },
            onSetPendingTrash = { pendingTrashUris = it },
            onSetPendingVaultSourceDelete = { pendingVaultSourceDelete = it }
        )
    }
    controllerRef = controller
    return controller
}
