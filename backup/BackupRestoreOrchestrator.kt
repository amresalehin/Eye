package com.amresalehin.emregallery.studio.backup

import android.content.Context
import android.net.Uri
import com.amresalehin.emregallery.intelligence.ask.AiStoreEvents
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.preferences.MediaCollectionsPreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Orchestrates `.emrebak` extraction, URI remapping, atomic database swapping, and post-restore cache sync.
 */
internal object BackupRestoreOrchestrator {

    suspend fun restoreBackup(
        context: Context,
        inputUri: Uri,
        currentMedia: List<MediaItem>,
        passphrase: String? = null,
        restoreMode: RestoreMode = RestoreMode.REPLACE,
        selectedCategories: Set<BackupCategory> = BackupCategory.entries.toSet(),
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupRestoreResult = withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val stagingDir = BackupArchiveIo.createStagingDir(appCtx, "restore")
            try {
                onProgress(BackupProgress("Reading backup archive…", 0.02f))
                val copiedInput = BackupArchiveIo.copyInputToTempFile(appCtx, inputUri, stagingDir) { copied, total ->
                    val ratio = if (total > 0L) (copied.toFloat() / total).coerceIn(0f, 1f) else 0.5f
                    onProgress(BackupProgress("Reading backup archive…", 0.02f + 0.14f * ratio))
                }
                val isEncrypted = IntelligenceBackupCrypto.isEncryptedFile(copiedInput)
                val plainZip = if (isEncrypted) {
                    if (passphrase.isNullOrEmpty()) throw BackupPassphraseRequiredException()
                    onProgress(BackupProgress("Unlocking encrypted backup…", 0.17f))
                    val decrypted = File(stagingDir, "decrypted.zip")
                    IntelligenceBackupCrypto.decryptFileToFile(
                        encryptedFile = copiedInput,
                        destPlainZipFile = decrypted,
                        passphrase = passphrase.toCharArray()
                    ) { processed, total ->
                        val frac = 0.18f + 0.14f * (processed.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                        onProgress(BackupProgress("Decrypting backup…", frac))
                    }
                    decrypted
                } else {
                    copiedInput
                }

                if (!BackupArchiveIo.isZipArchive(plainZip)) {
                    throw InvalidBackupArchiveException("Selected file is not a valid Emre backup (.emrebak).")
                }

                // Extract archive entries into staging with true compressed-byte progress.
                val extractStart = if (isEncrypted) 0.32f else 0.18f
                val extractSpan = 0.50f - extractStart
                onProgress(BackupProgress("Extracting snapshot…", extractStart))
                val extractedDir = File(stagingDir, "extracted").apply { mkdirs() }
                BackupArchiveIo.extractZipSafely(plainZip, extractedDir) { compressedRead, compressedTotal ->
                    val ratio = (compressedRead.toFloat() / compressedTotal.coerceAtLeast(1L)).coerceIn(0f, 1f)
                    onProgress(BackupProgress("Extracting snapshot…", extractStart + extractSpan * ratio))
                }

                val manifestFile = File(extractedDir, BackupArchiveIo.MANIFEST_ENTRY)
                if (!manifestFile.isFile) {
                    throw InvalidBackupArchiveException("Backup archive is missing manifest.json.")
                }
                val manifest = runCatching {
                    BackupJsonCodec.decodeManifest(manifestFile.readText(Charsets.UTF_8))
                }.getOrElse {
                    throw InvalidBackupArchiveException("Invalid backup manifest.", it)
                }
                BackupArchiveIo.validateManifest(manifest)

                val availableCategories = manifest.categories.mapNotNull { BackupCategory.fromId(it) }.toSet()
                val effectiveCategories = availableCategories.intersect(selectedCategories)
                if (effectiveCategories.isEmpty()) {
                    throw InvalidBackupArchiveException("None of the selected categories exist in this backup.")
                }

                // Compute portable URI remapping against the current device's library.
                onProgress(BackupProgress("Matching media library on this device…", 0.52f))
                val fingerprintsFile = File(extractedDir, BackupArchiveIo.MEDIA_MANIFEST_ENTRY)
                val fingerprints = if (fingerprintsFile.isFile) {
                    runCatching {
                        BackupJsonCodec.decodeMediaFingerprints(fingerprintsFile.readText(Charsets.UTF_8))
                    }.getOrDefault(emptyMap())
                } else emptyMap()
                val remapResult = BackupUriRemapper.buildRemap(fingerprints, currentMedia)

                // Validate and remap all selected staged SQLite databases BEFORE touching live DBs,
                // weighted by actual staged DB size so large databases reflect true work.
                val stagedDbsDir = File(extractedDir, "databases")
                val validStagedDbs = LinkedHashMap<String, File>()
                val dbNamesToRestore = effectiveCategories.flatMap { it.dbFileNames }.distinct()
                val presentStagedDbs = dbNamesToRestore.mapNotNull { dbName ->
                    val stagedDb = File(stagedDbsDir, dbName)
                    if (stagedDb.isFile && stagedDb.length() > 0L) {
                        Triple(dbName, stagedDb, stagedDb.length().coerceAtLeast(1L))
                    } else null
                }
                val totalDbBytes = presentStagedDbs.sumOf { it.third }.coerceAtLeast(1L)
                var processedDbBytes = 0L
                for ((dbName, stagedDb, dbWeightBytes) in presentStagedDbs) {
                    val startFrac = 0.56f + 0.30f * (processedDbBytes.toFloat() / totalDbBytes)
                    val stageVerb = if (restoreMode == RestoreMode.MERGE) "Preparing & merging" else "Remapping"
                    onProgress(BackupProgress("$stageVerb $dbName…", startFrac))
                    if (!BackupDatabaseRewriter.validateSqliteFile(stagedDb)) {
                        throw InvalidBackupArchiveException("Database '$dbName' failed integrity verification.")
                    }
                    if (remapResult.uriMap.isNotEmpty() ||
                        dbName == "emre_ai_metadata.db" ||
                        dbName == "ocr_search.db" ||
                        dbName == "emre_media_knowledge.db" ||
                        dbName == "emre_metadata.db"
                    ) {
                        BackupDatabaseRewriter.rewriteStagedDatabase(stagedDb, dbName, remapResult.uriMap)
                    }
                    val finalStagedDb = if (restoreMode == RestoreMode.MERGE) {
                        val liveDb = appCtx.getDatabasePath(dbName)
                        if (liveDb.isFile && liveDb.length() > 0L) {
                            val liveSnapshot = File(stagingDir, "live_$dbName")
                            val mergedDb = File(stagingDir, "merged_$dbName")
                            BackupDatabaseSwapHelper.snapshotDatabaseForExport(liveDb, liveSnapshot)
                            if (!BackupDatabaseRewriter.validateSqliteFile(liveSnapshot)) {
                                throw IllegalStateException("Live database '$dbName' could not be snapshotted cleanly for merge.")
                            }
                            if (dbName == "emre_ai_metadata.db") {
                                BackupDatabaseRewriter.mergeAiMetadataDatabase(liveSnapshot, stagedDb, mergedDb)
                            } else {
                                BackupDatabaseRewriter.mergeGenericDatabase(liveSnapshot, stagedDb, mergedDb, dbName)
                            }
                            if (!BackupDatabaseRewriter.validateSqliteFile(mergedDb)) {
                                throw IllegalStateException("Merged database '$dbName' failed integrity verification.")
                            }
                            mergedDb
                        } else {
                            stagedDb
                        }
                    } else {
                        stagedDb
                    }
                    validStagedDbs[dbName] = finalStagedDb
                    processedDbBytes += dbWeightBytes
                    val doneFrac = 0.56f + 0.30f * (processedDbBytes.toFloat() / totalDbBytes)
                    onProgress(BackupProgress("$stageVerb $dbName…", doneFrac))
                }

                // Pre-validate and decode JSON payloads BEFORE touching any live databases so
                // corrupt collections or custom places fail cleanly without half-restoring state.
                val collectionsFile = File(extractedDir, BackupArchiveIo.COLLECTIONS_ENTRY)
                val remappedCollections = if (BackupCategory.COLLECTIONS in effectiveCategories && collectionsFile.isFile) {
                    val decoded = runCatching {
                        BackupJsonCodec.decodeCollections(collectionsFile.readText(Charsets.UTF_8))
                    }.getOrElse {
                        throw InvalidBackupArchiveException("Backup archive contains invalid collections.json.", it)
                    }
                    BackupJsonCodec.remapCollections(decoded, remapResult.uriMap)
                } else null

                val customPlacesFile = File(extractedDir, BackupArchiveIo.CUSTOM_PLACES_ENTRY)
                val validatedCustomPlacesJson = if (
                    (BackupCategory.EXIF_AND_MAP in effectiveCategories || BackupCategory.COLLECTIONS in effectiveCategories) &&
                    customPlacesFile.isFile
                ) {
                    val raw = customPlacesFile.readText(Charsets.UTF_8)
                    if (raw.isBlank()) {
                        null
                    } else {
                        if (!com.amresalehin.emregallery.gallery.map.CustomPlaceStore.getInstance(appCtx).isValidBackupJson(raw)) {
                            throw InvalidBackupArchiveException("Backup archive contains invalid custom_places.json.")
                        }
                        raw
                    }
                } else null

                val appSettingsFile = File(extractedDir, BackupExpandedDataHelper.APP_SETTINGS_ENTRY)
                val validatedAppSettingsJson = if (
                    BackupCategory.SETTINGS_AND_WORKFLOWS in effectiveCategories &&
                    appSettingsFile.isFile
                ) {
                    val raw = appSettingsFile.readText(Charsets.UTF_8)
                    if (raw.isBlank()) {
                        null
                    } else {
                        if (!BackupExpandedDataHelper.isValidAppSettingsJson(raw)) {
                            throw InvalidBackupArchiveException("Backup archive contains invalid app_settings.json.")
                        }
                        raw
                    }
                } else null

                // Once we begin swapping live databases and applying collections, run under
                // NonCancellable so navigating away or coroutine cancellation cannot leave
                // the user's databases in a half-restored state.
                val collectionsRestored = withContext(NonCancellable) {
                    onProgress(BackupProgress("Applying restored databases…", 0.87f))
                    runCatching { com.amresalehin.emregallery.IndexingForegroundService.cancelAndAwaitIdle(appCtx) }
                    val quiesceDeadline = System.currentTimeMillis() + 5_000L
                    while (System.currentTimeMillis() < quiesceDeadline) {
                        val faceBusy = com.amresalehin.emregallery.people.engine.FaceProcessingCoordinator.isBusy()
                        val serviceRunning = com.amresalehin.emregallery.IndexingForegroundService.taskStates.value.values.any { it.running }
                        if (!faceBusy && !serviceRunning) break
                        delay(100L)
                    }
                    BackupDatabaseSwapHelper.resetAllStoreSingletons()

                    BackupDatabaseSwapHelper.swapStagedDatabasesWithRollback(appCtx, validStagedDbs) { swappedCount, totalCount ->
                        val frac = 0.88f + 0.06f * (swappedCount.toFloat() / totalCount.coerceAtLeast(1))
                        onProgress(BackupProgress("Applying restored databases ($swappedCount/$totalCount)…", frac))
                    }

                    // Restore user collections if selected and present.
                    var restoredCollections = false
                    if (remappedCollections != null) {
                        onProgress(BackupProgress("Restoring albums & curation…", 0.95f))
                        val prefs = MediaCollectionsPreferencesManager(appCtx)
                        prefs.restoreSnapshot(remappedCollections, replaceExisting = (restoreMode == RestoreMode.REPLACE))
                        restoredCollections = true
                    }

                    // Restore custom map places if present in backup.
                    if (validatedCustomPlacesJson != null) {
                        com.amresalehin.emregallery.gallery.map.CustomPlaceStore.getInstance(appCtx)
                            .restoreFromBackupJson(
                                rawJson = validatedCustomPlacesJson,
                                replaceExisting = (restoreMode == RestoreMode.REPLACE)
                            )
                    }

                    // Restore non-secret settings & stack curation preferences if present in backup.
                    if (validatedAppSettingsJson != null) {
                        onProgress(BackupProgress("Restoring settings & workflows…", 0.96f))
                        BackupExpandedDataHelper.restoreAppSettingsJson(
                            context = appCtx,
                            rawJson = validatedAppSettingsJson,
                            uriMap = remapResult.uriMap,
                            replaceExisting = (restoreMode == RestoreMode.REPLACE)
                        )
                    }

                    // Restore expanded file stores (Batch Organizer, Date Fixer, Transcripts, Timeline, Locked Vault).
                    if (BackupCategory.SETTINGS_AND_WORKFLOWS in effectiveCategories ||
                        BackupCategory.TRANSCRIPTS_AND_TIMELINE in effectiveCategories ||
                        BackupCategory.LOCKED_VAULT in effectiveCategories
                    ) {
                        onProgress(BackupProgress("Restoring local files & workflows…", 0.98f))
                        BackupExpandedDataHelper.restoreCategoryFiles(
                            context = appCtx,
                            extractedDir = extractedDir,
                            categories = effectiveCategories,
                            replaceExisting = (restoreMode == RestoreMode.REPLACE)
                        )
                    }

                    // Invalidate all in-memory/persistent caches and notify every store event bus
                    // so all mounted ViewModels, SearchEngine, and UI screens resync immediately.
                    BackupSummaryInspector.invalidateCachedLocalSummary()
                    runCatching { com.amresalehin.emregallery.intelligence.indexing.IndexingStatusCountsCache.clear(appCtx) }
                    runCatching { com.amresalehin.emregallery.intelligence.semantic.ConstellationOverviewSnapshotCache.clear(appCtx) }
                    if (BackupCategory.SEMANTIC in effectiveCategories) {
                        runCatching { com.amresalehin.emregallery.intelligence.semantic.EmbeddingGraphCacheStore.getInstance(appCtx).clearAll() }
                    }
                    runCatching { com.amresalehin.emregallery.intelligence.semantic.ConstellationViewModel.clearCachedState() }
                    runCatching { com.amresalehin.emregallery.search.SearchEngine.clearDiscoveryCache() }
                    runCatching { com.amresalehin.emregallery.gallery.map.PhotoMapBackgroundIndexer.resetForRestore() }
                    runCatching { com.amresalehin.emregallery.people.data.FaceThumbnailFetcher.clearAll(appCtx) }
                    runCatching { AiStoreEvents.notifyMediaUpdated() }
                    runCatching { com.amresalehin.emregallery.people.data.FaceStoreEvents.notifyAllUpdated() }
                    runCatching { com.amresalehin.emregallery.intelligence.semantic.SemanticStoreEvents.notifyUpdated() }
                    runCatching { com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeEvents.notifyUpdated() }
                    runCatching { com.amresalehin.emregallery.core.catalog.MediaNoteEvents.notifyChanged() }
                    runCatching { com.amresalehin.emregallery.core.catalog.MediaColorEvents.notifyChanged() }
                    runCatching { com.amresalehin.emregallery.pkm.vault.KnowledgeLinkEvents.notifyChanged() }
                    runCatching { com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphEvents.notifyChanged() }
                    runCatching { BackupRestoreEvents.notifyRestoreCompleted(effectiveCategories) }
                    restoredCollections
                }

                onProgress(BackupProgress("Restore complete", 1f))

                BackupRestoreResult(
                    restoredCategories = effectiveCategories,
                    restoredDatabaseCount = validStagedDbs.size,
                    collectionsRestored = collectionsRestored,
                    exactMatches = remapResult.exactCount,
                    remappedMatches = remapResult.remappedCount,
                    unmatchedCount = remapResult.unmatchedCount
                )
            } finally {
                stagingDir.deleteRecursively()
            }
    }
}
