package com.amresalehin.emregallery.studio.backup

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.core.catalog.MediaItem
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/**
 * Exports and restores portable `.emrebak` snapshots of Emre's local intelligence:
 * SQLite stores (People/Faces, OCR, AI Metadata, Semantic Embeddings, EXIF & Map Cache)
 * and user curation (Custom Albums, Favourites, Archive, Manual Tags/People, Recent Searches),
 * with optional PBKDF2 + AES-256-GCM passphrase encryption and automatic cross-device
 * MediaStore URI remapping.
 */
object IntelligenceBackupManager {

    private val operationMutex = Mutex()
    private val activeOperations = AtomicInteger(0)

    fun isOperationInProgress(): Boolean = activeOperations.get() > 0

    fun peekCachedLocalSummary(): LocalIntelligenceSummary? =
        BackupSummaryInspector.peekCachedLocalSummary()

    suspend fun inspectLocalSummary(context: Context): LocalIntelligenceSummary =
        BackupSummaryInspector.inspectLocalSummary(context)

    suspend fun exportBackup(
        context: Context,
        outputUri: Uri,
        currentMedia: List<MediaItem>,
        options: BackupOptions,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupExportResult = operationMutex.withLock {
        activeOperations.incrementAndGet()
        try {
            BackupExportOrchestrator.exportBackup(
                context = context,
                outputUri = outputUri,
                currentMedia = currentMedia,
                options = options,
                onProgress = onProgress
            )
        } finally {
            activeOperations.decrementAndGet()
        }
    }

    /**
     * Inspects a `.emrebak` archive and returns its manifest preview.
     * Throws [BackupPassphraseRequiredException] if encrypted and no passphrase was supplied,
     * or [InvalidBackupPassphraseException] if the passphrase is wrong.
     */
    suspend fun inspectBackupFile(
        context: Context,
        inputUri: Uri,
        passphrase: String? = null,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupPreview {
        activeOperations.incrementAndGet()
        return try {
            BackupSummaryInspector.inspectBackupFile(
                context = context,
                inputUri = inputUri,
                passphrase = passphrase,
                onProgress = onProgress
            )
        } finally {
            activeOperations.decrementAndGet()
        }
    }

    /**
     * Restores selected categories from a `.emrebak` archive, automatically remapping MediaStore
     * URIs to match the current device's media library in an isolated staging directory before
     * atomically replacing live databases.
     */
    suspend fun restoreBackup(
        context: Context,
        inputUri: Uri,
        currentMedia: List<MediaItem>,
        passphrase: String? = null,
        restoreMode: RestoreMode = RestoreMode.REPLACE,
        selectedCategories: Set<BackupCategory> = BackupCategory.entries.toSet(),
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupRestoreResult = operationMutex.withLock {
        activeOperations.incrementAndGet()
        try {
            BackupRestoreOrchestrator.restoreBackup(
                context = context,
                inputUri = inputUri,
                currentMedia = currentMedia,
                passphrase = passphrase,
                restoreMode = restoreMode,
                selectedCategories = selectedCategories,
                onProgress = onProgress
            )
        } finally {
            activeOperations.decrementAndGet()
        }
    }
}
