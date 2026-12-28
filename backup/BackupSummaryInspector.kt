package com.amresalehin.emregallery.studio.backup

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.core.preferences.MediaCollectionsPreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Inspects local intelligence stores and validates `.emrebak` archive manifests.
 */
internal object BackupSummaryInspector {

    @Volatile
    private var cachedLocalSummary: LocalIntelligenceSummary? = null

    fun peekCachedLocalSummary(): LocalIntelligenceSummary? = cachedLocalSummary

    fun invalidateCachedLocalSummary() {
        cachedLocalSummary = null
    }

    suspend fun inspectLocalSummary(context: Context): LocalIntelligenceSummary = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val collectionsPrefs = MediaCollectionsPreferencesManager(appCtx)

        val sizeByCategory = LinkedHashMap<BackupCategory, Long>()
        var totalDbBytes = 0L
        for (cat in BackupCategory.entries) {
            var catBytes = 0L
            for (dbName in cat.dbFileNames) {
                catBytes += BackupDatabaseSwapHelper.databaseDiskSize(appCtx, dbName)
            }
            catBytes += BackupExpandedDataHelper.computeCategoryExtraBytes(appCtx, cat)
            sizeByCategory[cat] = catBytes
            totalDbBytes += catBytes
        }

        val customAlbums = runCatching { collectionsPrefs.customAlbums.first().size }.getOrDefault(0)
        val favourites = runCatching { collectionsPrefs.favourites.first().size }.getOrDefault(0)
        val archived = runCatching { collectionsPrefs.archive.first().size }.getOrDefault(0)

        val namedPeople = BackupDatabaseSwapHelper.queryCountSafe(
            appCtx,
            "face_index.db",
            "SELECT COUNT(*) FROM people WHERE TRIM(display_name) != ''"
        )
        val faces = BackupDatabaseSwapHelper.queryCountSafe(appCtx, "face_index.db", "SELECT COUNT(*) FROM faces")
        val ocrDocs = BackupDatabaseSwapHelper.queryCountSafe(appCtx, "ocr_search.db", "SELECT COUNT(*) FROM ocr_search_documents")
        val aiCount = BackupDatabaseSwapHelper.queryCountSafe(appCtx, "emre_ai_metadata.db", "SELECT COUNT(*) FROM ai_media_analysis WHERE status = 'completed'")
        val semanticCount = BackupDatabaseSwapHelper.queryCountSafe(
            appCtx,
            "emre_semantic_embeddings.db",
            "SELECT COUNT(DISTINCT media_uri) FROM semantic_embeddings"
        )
        val mapCount = BackupDatabaseSwapHelper.queryCountSafe(
            appCtx,
            "photo_map_locations.db",
            "SELECT COUNT(*) FROM photo_locations WHERE latitude IS NOT NULL AND longitude IS NOT NULL"
        )

        val workflowFiles = BackupExpandedDataHelper.countWorkflowFiles(appCtx)
        val transcriptEntries = BackupExpandedDataHelper.countTranscriptEntries(appCtx)
        val timelineFiles = BackupExpandedDataHelper.countTimelineFiles(appCtx)
        val lockedVaultFiles = BackupExpandedDataHelper.countLockedVaultFiles(appCtx)

        LocalIntelligenceSummary(
            totalDatabaseBytes = totalDbBytes,
            databaseSizeByCategory = sizeByCategory,
            customAlbumCount = customAlbums,
            favouriteCount = favourites,
            archivedCount = archived,
            namedPeopleCount = namedPeople,
            faceCount = faces,
            ocrDocumentCount = ocrDocs,
            aiAnalysisCount = aiCount,
            semanticEmbeddingCount = semanticCount,
            mappedLocationCount = mapCount,
            workflowFileCount = workflowFiles,
            transcriptCount = transcriptEntries,
            timelineFileCount = timelineFiles,
            lockedVaultFileCount = lockedVaultFiles
        ).also { cachedLocalSummary = it }
    }

    suspend fun inspectBackupFile(
        context: Context,
        inputUri: Uri,
        passphrase: String? = null,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupPreview = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val stagingDir = BackupArchiveIo.createStagingDir(appCtx, "inspect")
        try {
            onProgress(BackupProgress("Reading backup file…", 0.02f))
            val copiedInput = BackupArchiveIo.copyInputToTempFile(appCtx, inputUri, stagingDir) { copied, total ->
                val ratio = if (total > 0L) (copied.toFloat() / total).coerceIn(0f, 1f) else 0.5f
                onProgress(BackupProgress("Reading backup file…", 0.02f + 0.43f * ratio))
            }
            val isEncrypted = IntelligenceBackupCrypto.isEncryptedFile(copiedInput)
            val plainZip = if (isEncrypted) {
                if (passphrase.isNullOrEmpty()) throw BackupPassphraseRequiredException()
                onProgress(BackupProgress("Unlocking encrypted backup…", 0.46f))
                val decrypted = File(stagingDir, "decrypted.zip")
                IntelligenceBackupCrypto.decryptFileToFile(
                    encryptedFile = copiedInput,
                    destPlainZipFile = decrypted,
                    passphrase = passphrase.toCharArray()
                ) { processed, total ->
                    val frac = 0.48f + 0.40f * (processed.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                    onProgress(BackupProgress("Decrypting backup…", frac))
                }
                decrypted
            } else {
                copiedInput
            }

            if (!BackupArchiveIo.isZipArchive(plainZip)) {
                throw InvalidBackupArchiveException("Selected file is not a valid Emre backup (.emrebak).")
            }

            onProgress(BackupProgress("Reading backup manifest…", 0.90f))
            val manifestJson = BackupArchiveIo.readZipTextEntry(plainZip, BackupArchiveIo.MANIFEST_ENTRY)
                ?: throw InvalidBackupArchiveException("Backup file is missing manifest.json.")
            val manifest = runCatching { BackupJsonCodec.decodeManifest(manifestJson) }
                .getOrElse { throw InvalidBackupArchiveException("Invalid backup manifest.", it) }
            BackupArchiveIo.validateManifest(manifest)
            onProgress(BackupProgress("Inspection complete", 1f))

            BackupPreview(
                manifest = manifest,
                isEncrypted = isEncrypted,
                archiveSizeBytes = copiedInput.length()
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }
}
