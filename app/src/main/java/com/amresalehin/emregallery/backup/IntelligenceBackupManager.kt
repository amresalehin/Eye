package com.amresalehin.emregallery.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import com.amresalehin.emregallery.ai.AiMetadataStore
import com.amresalehin.emregallery.ai.AiStoreEvents
import com.amresalehin.emregallery.data.ExifMetadataCache
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.PhotoMapLocationCache
import com.amresalehin.emregallery.data.preferences.MediaCollectionsPreferencesManager
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.ocr.OcrResultStore
import com.amresalehin.emregallery.ocr.OcrSearchIndex
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exports and restores portable `.emrebak` snapshots of Emre Gallery's local intelligence:
 * SQLite stores (People/Faces, OCR, AI Metadata, Semantic Embeddings, EXIF & Map Cache)
 * and user curation (Custom Albums, Favourites, Archive, Manual Tags/People, Recent Searches),
 * with optional PBKDF2 + AES-256-GCM passphrase encryption and automatic cross-device
 * MediaStore URI remapping.
 */
object IntelligenceBackupManager {

    private const val MANIFEST_ENTRY = "manifest.json"
    private const val MEDIA_MANIFEST_ENTRY = "media_manifest.json"
    private const val COLLECTIONS_ENTRY = "collections.json"
    private const val CUSTOM_PLACES_ENTRY = "custom_places.json"
    private const val DATABASES_PREFIX = "databases/"
    private const val BUFFER_BYTES = 64 * 1024

    private val operationMutex = Mutex()
    private val activeOperations = AtomicInteger(0)

    fun isOperationInProgress(): Boolean = activeOperations.get() > 0

    @Volatile
    private var cachedLocalSummary: LocalIntelligenceSummary? = null

    fun peekCachedLocalSummary(): LocalIntelligenceSummary? = cachedLocalSummary

    suspend fun inspectLocalSummary(context: Context): LocalIntelligenceSummary = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val collectionsPrefs = MediaCollectionsPreferencesManager(appCtx)

        val sizeByCategory = LinkedHashMap<BackupCategory, Long>()
        var totalDbBytes = 0L
        for (cat in BackupCategory.entries) {
            var catBytes = 0L
            for (dbName in cat.dbFileNames) {
                catBytes += databaseDiskSize(appCtx, dbName)
            }
            sizeByCategory[cat] = catBytes
            totalDbBytes += catBytes
        }

        val customAlbums = runCatching { collectionsPrefs.customAlbums.first().size }.getOrDefault(0)
        val favourites = runCatching { collectionsPrefs.favourites.first().size }.getOrDefault(0)
        val archived = runCatching { collectionsPrefs.archive.first().size }.getOrDefault(0)

        val namedPeople = queryCountSafe(
            appCtx,
            "face_index.db",
            "SELECT COUNT(*) FROM people WHERE TRIM(name) != ''"
        )
        val faces = queryCountSafe(appCtx, "face_index.db", "SELECT COUNT(*) FROM faces")
        val ocrDocs = queryCountSafe(appCtx, "ocr_search.db", "SELECT COUNT(*) FROM ocr_search_documents")
        val aiCount = queryCountSafe(appCtx, "emre_ai_metadata.db", "SELECT COUNT(*) FROM ai_media_analysis WHERE status = 'completed'")
        val semanticCount = queryCountSafe(
            appCtx,
            "emre_semantic_embeddings.db",
            "SELECT COUNT(DISTINCT media_uri) FROM semantic_embeddings"
        )
        val mapCount = queryCountSafe(
            appCtx,
            "photo_map_locations.db",
            "SELECT COUNT(*) FROM photo_locations WHERE latitude IS NOT NULL AND longitude IS NOT NULL"
        )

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
            mappedLocationCount = mapCount
        ).also { cachedLocalSummary = it }
    }

    suspend fun exportBackup(
        context: Context,
        outputUri: Uri,
        currentMedia: List<MediaItem>,
        options: BackupOptions,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupExportResult = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val categories = options.categories
            require(categories.isNotEmpty()) { "Select at least one category to back up." }

            activeOperations.incrementAndGet()
            val stagingDir = try {
                createStagingDir(appCtx, "export")
            } catch (t: Throwable) {
                activeOperations.decrementAndGet()
                throw t
            }
            try {
                onProgress(BackupProgress("Preparing local databases…", 0.1f))
                val stagedDbFiles = LinkedHashMap<String, File>()
                val referencedUris = LinkedHashSet<String>()

                // Create WAL-safe, self-contained SQLite snapshots of each selected database.
                val dbNamesToExport = categories.flatMap { it.dbFileNames }.distinct()
                for ((idx, dbName) in dbNamesToExport.withIndex()) {
                    val liveDb = appCtx.getDatabasePath(dbName)
                    if (!liveDb.isFile || liveDb.length() == 0L) continue
                    val stagedDb = File(stagingDir, dbName)
                    snapshotDatabaseForExport(liveDb, stagedDb)
                    if (!BackupDatabaseRewriter.validateSqliteFile(stagedDb)) {
                        stagedDb.delete()
                        throw IllegalStateException("Local database '$dbName' could not be snapshotted cleanly.")
                    }
                    stagedDbFiles[dbName] = stagedDb
                    referencedUris.addAll(BackupDatabaseRewriter.collectReferencedUris(stagedDb, dbName))
                    val frac = 0.1f + 0.35f * ((idx + 1).toFloat() / dbNamesToExport.size.coerceAtLeast(1))
                    onProgress(BackupProgress("Snapshotting $dbName…", frac))
                }

                // Read user collections if selected.
                val collectionsSnapshot = if (BackupCategory.COLLECTIONS in categories) {
                    onProgress(BackupProgress("Reading albums & curation…", 0.5f))
                    val prefs = MediaCollectionsPreferencesManager(appCtx)
                    BackupCollectionsSnapshot(
                        favourites = prefs.favourites.first(),
                        archive = prefs.archive.first(),
                        customAlbums = prefs.customAlbums.first(),
                        customTagsMap = prefs.customTagsMap.first(),
                        customPeopleMap = prefs.customPeopleMap.first(),
                        recentSearches = prefs.recentSearches.first()
                    ).also { snap ->
                        referencedUris.addAll(snap.allReferencedUris())
                    }
                } else null

                val includeCustomPlaces = BackupCategory.EXIF_AND_MAP in categories || BackupCategory.COLLECTIONS in categories
                val customPlacesStore = if (includeCustomPlaces) {
                    com.amresalehin.emregallery.data.CustomPlaceStore.getInstance(appCtx)
                } else null
                val customPlacesCount = customPlacesStore?.getPlaces()?.size ?: 0
                val customPlacesJson = if (customPlacesStore != null && customPlacesCount > 0) {
                    customPlacesStore.exportPlacesJson()
                } else null

                // Build portable media fingerprints for all referenced URIs found in currentMedia.
                onProgress(BackupProgress("Building portable media fingerprints…", 0.6f))
                val mediaByUri = currentMedia.associateBy { it.uri }
                val fingerprints = LinkedHashMap<String, MediaFingerprint>(referencedUris.size)
                for (uri in referencedUris) {
                    val item = mediaByUri[uri] ?: continue
                    fingerprints[uri] = MediaFingerprint(
                        uri = item.uri,
                        name = item.name,
                        relativePath = item.relativePath,
                        sizeBytes = item.sizeBytes,
                        dateTakenMillis = item.dateTakenMillis,
                        dateModifiedSeconds = item.dateModifiedSeconds,
                        mimeType = item.mimeType
                    )
                }

                val summaryCounts = buildMap {
                    collectionsSnapshot?.let {
                        put("albums", it.customAlbums.size)
                        put("favourites", it.favourites.size)
                        put("archive", it.archive.size)
                    }
                    if (BackupCategory.FACES in categories) {
                        put("people", queryCountSafe(appCtx, "face_index.db", "SELECT COUNT(*) FROM people WHERE TRIM(name) != ''"))
                        put("faces", queryCountSafe(appCtx, "face_index.db", "SELECT COUNT(*) FROM faces"))
                    }
                    if (BackupCategory.OCR in categories) {
                        put("ocr", queryCountSafe(appCtx, "ocr_search.db", "SELECT COUNT(*) FROM ocr_search_documents"))
                    }
                    if (BackupCategory.AI_METADATA in categories) {
                        put("ai", queryCountSafe(appCtx, "emre_ai_metadata.db", "SELECT COUNT(*) FROM ai_media_analysis WHERE status = 'completed'"))
                    }
                    if (BackupCategory.SEMANTIC in categories) {
                        put("semantic", queryCountSafe(appCtx, "emre_semantic_embeddings.db", "SELECT COUNT(DISTINCT media_uri) FROM semantic_embeddings"))
                    }
                    if (includeCustomPlaces && customPlacesCount > 0) {
                        put("custom_places", customPlacesCount)
                    }
                }

                val appVersion = runCatching {
                    appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).versionName ?: "0.1.0"
                }.getOrDefault("0.1.0")

                val encrypted = !options.passphrase.isNullOrEmpty()
                val manifest = BackupManifest(
                    createdAtMillis = System.currentTimeMillis(),
                    appVersionName = appVersion,
                    deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                    encrypted = encrypted,
                    categories = categories.map { it.id },
                    databaseFiles = stagedDbFiles.keys.toList(),
                    mediaFingerprintCount = fingerprints.size,
                    summaryCounts = summaryCounts
                )

                // Assemble plain ZIP into staging.
                onProgress(BackupProgress("Compressing archive…", 0.72f))
                val plainZipFile = File(stagingDir, "payload.zip")
                ZipOutputStream(BufferedOutputStream(FileOutputStream(plainZipFile), BUFFER_BYTES)).use { zipOut ->
                    writeTextZipEntry(zipOut, MANIFEST_ENTRY, BackupJsonCodec.encodeManifest(manifest))
                    writeTextZipEntry(zipOut, MEDIA_MANIFEST_ENTRY, BackupJsonCodec.encodeMediaFingerprints(fingerprints))
                    if (collectionsSnapshot != null) {
                        writeTextZipEntry(zipOut, COLLECTIONS_ENTRY, BackupJsonCodec.encodeCollections(collectionsSnapshot))
                    }
                    if (customPlacesJson != null) {
                        writeTextZipEntry(zipOut, CUSTOM_PLACES_ENTRY, customPlacesJson)
                    }
                    for ((dbName, dbFile) in stagedDbFiles) {
                        writeFileZipEntry(zipOut, "$DATABASES_PREFIX$dbName", dbFile)
                    }
                }

                // Stream plain or encrypted payload to destination SAF Uri.
                onProgress(
                    BackupProgress(
                        if (encrypted) "Encrypting & writing backup…" else "Writing backup file…",
                        0.88f
                    )
                )
                val bytesWritten = writeOutputArchive(appCtx, outputUri, plainZipFile, options.passphrase)
                onProgress(BackupProgress("Backup complete", 1f))

                BackupExportResult(
                    bytesWritten = bytesWritten,
                    includedCategories = categories,
                    databaseCount = stagedDbFiles.size,
                    fingerprintedMediaCount = fingerprints.size,
                    encrypted = encrypted
                )
            } finally {
                try {
                    stagingDir.deleteRecursively()
                } finally {
                    activeOperations.decrementAndGet()
                }
            }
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
    ): BackupPreview = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        activeOperations.incrementAndGet()
        val stagingDir = try {
            createStagingDir(appCtx, "inspect")
        } catch (t: Throwable) {
            activeOperations.decrementAndGet()
            throw t
        }
        try {
            onProgress(BackupProgress("Reading backup file…", 0.2f))
            val copiedInput = copyInputToTempFile(appCtx, inputUri, stagingDir)
            val isEncrypted = IntelligenceBackupCrypto.isEncryptedFile(copiedInput)
            val plainZip = if (isEncrypted) {
                if (passphrase.isNullOrEmpty()) throw BackupPassphraseRequiredException()
                onProgress(BackupProgress("Decrypting backup…", 0.5f))
                val decrypted = File(stagingDir, "decrypted.zip")
                IntelligenceBackupCrypto.decryptFileToFile(copiedInput, decrypted, passphrase.toCharArray())
                decrypted
            } else {
                copiedInput
            }

            if (!isZipArchive(plainZip)) {
                throw InvalidBackupArchiveException("Selected file is not a valid Emre Gallery backup (.emrebak).")
            }

            onProgress(BackupProgress("Reading backup manifest…", 0.85f))
            val manifestJson = readZipTextEntry(plainZip, MANIFEST_ENTRY)
                ?: throw InvalidBackupArchiveException("Backup file is missing manifest.json.")
            val manifest = runCatching { BackupJsonCodec.decodeManifest(manifestJson) }
                .getOrElse { throw InvalidBackupArchiveException("Invalid backup manifest.", it) }
            validateManifest(manifest)
            onProgress(BackupProgress("Inspection complete", 1f))

            BackupPreview(
                manifest = manifest,
                isEncrypted = isEncrypted,
                archiveSizeBytes = copiedInput.length()
            )
        } finally {
            try {
                stagingDir.deleteRecursively()
            } finally {
                activeOperations.decrementAndGet()
            }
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
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            activeOperations.incrementAndGet()
            val stagingDir = try {
                createStagingDir(appCtx, "restore")
            } catch (t: Throwable) {
                activeOperations.decrementAndGet()
                throw t
            }
            try {
                onProgress(BackupProgress("Reading backup archive…", 0.1f))
                val copiedInput = copyInputToTempFile(appCtx, inputUri, stagingDir)
                val isEncrypted = IntelligenceBackupCrypto.isEncryptedFile(copiedInput)
                val plainZip = if (isEncrypted) {
                    if (passphrase.isNullOrEmpty()) throw BackupPassphraseRequiredException()
                    onProgress(BackupProgress("Decrypting backup…", 0.2f))
                    val decrypted = File(stagingDir, "decrypted.zip")
                    IntelligenceBackupCrypto.decryptFileToFile(copiedInput, decrypted, passphrase.toCharArray())
                    decrypted
                } else {
                    copiedInput
                }

                if (!isZipArchive(plainZip)) {
                    throw InvalidBackupArchiveException("Selected file is not a valid Emre Gallery backup (.emrebak).")
                }

                // Extract archive entries into staging.
                onProgress(BackupProgress("Extracting snapshot…", 0.32f))
                val extractedDir = File(stagingDir, "extracted").apply { mkdirs() }
                extractZipSafely(plainZip, extractedDir)

                val manifestFile = File(extractedDir, MANIFEST_ENTRY)
                if (!manifestFile.isFile) {
                    throw InvalidBackupArchiveException("Backup archive is missing manifest.json.")
                }
                val manifest = runCatching {
                    BackupJsonCodec.decodeManifest(manifestFile.readText(Charsets.UTF_8))
                }.getOrElse {
                    throw InvalidBackupArchiveException("Invalid backup manifest.", it)
                }
                validateManifest(manifest)

                val availableCategories = manifest.categories.mapNotNull { BackupCategory.fromId(it) }.toSet()
                val effectiveCategories = availableCategories.intersect(selectedCategories)
                if (effectiveCategories.isEmpty()) {
                    throw InvalidBackupArchiveException("None of the selected categories exist in this backup.")
                }

                // Compute portable URI remapping against the current device's library.
                onProgress(BackupProgress("Matching media library on this device…", 0.45f))
                val fingerprintsFile = File(extractedDir, MEDIA_MANIFEST_ENTRY)
                val fingerprints = if (fingerprintsFile.isFile) {
                    runCatching {
                        BackupJsonCodec.decodeMediaFingerprints(fingerprintsFile.readText(Charsets.UTF_8))
                    }.getOrDefault(emptyMap())
                } else emptyMap()
                val remapResult = BackupUriRemapper.buildRemap(fingerprints, currentMedia)

                // Validate and remap all selected staged SQLite databases BEFORE touching live DBs.
                val stagedDbsDir = File(extractedDir, "databases")
                val validStagedDbs = LinkedHashMap<String, File>()
                val dbNamesToRestore = effectiveCategories.flatMap { it.dbFileNames }.distinct()
                for ((idx, dbName) in dbNamesToRestore.withIndex()) {
                    val stagedDb = File(stagedDbsDir, dbName)
                    if (!stagedDb.isFile || stagedDb.length() == 0L) continue
                    if (!BackupDatabaseRewriter.validateSqliteFile(stagedDb)) {
                        throw InvalidBackupArchiveException("Database '$dbName' failed integrity verification.")
                    }
                    if (remapResult.uriMap.isNotEmpty() || dbName == "emre_ai_metadata.db" || dbName == "ocr_search.db") {
                        BackupDatabaseRewriter.rewriteStagedDatabase(stagedDb, dbName, remapResult.uriMap)
                    }
                    val finalStagedDb = if (restoreMode == RestoreMode.MERGE) {
                        val liveDb = appCtx.getDatabasePath(dbName)
                        if (liveDb.isFile && liveDb.length() > 0L) {
                            val liveSnapshot = File(stagingDir, "live_$dbName")
                            val mergedDb = File(stagingDir, "merged_$dbName")
                            snapshotDatabaseForExport(liveDb, liveSnapshot)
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
                    val frac = 0.50f + 0.30f * ((idx + 1).toFloat() / dbNamesToRestore.size.coerceAtLeast(1))
                    onProgress(BackupProgress("Remapping $dbName…", frac))
                }

                // Once we begin swapping live databases and applying collections, run under
                // NonCancellable so navigating away or coroutine cancellation cannot leave
                // the user's databases in a half-restored state.
                val collectionsRestored = withContext(NonCancellable) {
                    onProgress(BackupProgress("Applying restored databases…", 0.84f))
                    runCatching { com.amresalehin.emregallery.IndexingForegroundService.cancelAndAwaitIdle(appCtx) }
                    val quiesceDeadline = System.currentTimeMillis() + 5_000L
                    while (System.currentTimeMillis() < quiesceDeadline) {
                        val faceBusy = com.amresalehin.emregallery.face.FaceProcessingCoordinator.isBusy()
                        val serviceRunning = com.amresalehin.emregallery.IndexingForegroundService.taskStates.value.values.any { it.running }
                        if (!faceBusy && !serviceRunning) break
                        delay(100L)
                    }
                    resetAllStoreSingletons()

                    swapStagedDatabasesWithRollback(appCtx, validStagedDbs)

                    // Restore user collections if selected and present.
                    var restoredCollections = false
                    val collectionsFile = File(extractedDir, COLLECTIONS_ENTRY)
                    if (BackupCategory.COLLECTIONS in effectiveCategories && collectionsFile.isFile) {
                        onProgress(BackupProgress("Restoring albums & curation…", 0.94f))
                        val decoded = BackupJsonCodec.decodeCollections(collectionsFile.readText(Charsets.UTF_8))
                        val remapped = BackupJsonCodec.remapCollections(decoded, remapResult.uriMap)
                        val prefs = MediaCollectionsPreferencesManager(appCtx)
                        prefs.restoreSnapshot(remapped, replaceExisting = (restoreMode == RestoreMode.REPLACE))
                        restoredCollections = true
                    }

                    // Restore custom map places if present in backup.
                    val customPlacesFile = File(extractedDir, CUSTOM_PLACES_ENTRY)
                    if ((BackupCategory.EXIF_AND_MAP in effectiveCategories || BackupCategory.COLLECTIONS in effectiveCategories) &&
                        customPlacesFile.isFile
                    ) {
                        com.amresalehin.emregallery.data.CustomPlaceStore.getInstance(appCtx)
                            .restoreFromBackupJson(
                                rawJson = customPlacesFile.readText(Charsets.UTF_8),
                                replaceExisting = (restoreMode == RestoreMode.REPLACE)
                            )
                    }

                    // Invalidate all in-memory/persistent caches and notify every store event bus
                    // so all mounted ViewModels, SearchEngine, and UI screens resync immediately.
                    cachedLocalSummary = null
                    runCatching { com.amresalehin.emregallery.ui.IndexingStatusCountsCache.clear(appCtx) }
                    runCatching { com.amresalehin.emregallery.ui.ConstellationOverviewSnapshotCache.clear(appCtx) }
                    if (BackupCategory.SEMANTIC in effectiveCategories) {
                        runCatching { com.amresalehin.emregallery.semantic.EmbeddingGraphCacheStore.getInstance(appCtx).clearAll() }
                    }
                    runCatching { com.amresalehin.emregallery.ui.ConstellationViewModel.clearCachedState() }
                    runCatching { com.amresalehin.emregallery.data.SearchEngine.clearDiscoveryCache() }
                    runCatching { com.amresalehin.emregallery.ui.PhotoMapBackgroundIndexer.resetForRestore() }
                    runCatching { com.amresalehin.emregallery.data.FaceThumbnailFetcher.clearAll(appCtx) }
                    runCatching { AiStoreEvents.notifyMediaUpdated() }
                    runCatching { com.amresalehin.emregallery.face.FaceStoreEvents.notifyAllUpdated() }
                    runCatching { com.amresalehin.emregallery.semantic.SemanticStoreEvents.notifyUpdated() }
                    runCatching { com.amresalehin.emregallery.semantic.MediaKnowledgeEvents.notifyUpdated() }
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
                try {
                    stagingDir.deleteRecursively()
                } finally {
                    activeOperations.decrementAndGet()
                }
            }
        }
    }

    private fun validateManifest(manifest: BackupManifest) {
        if (manifest.formatVersion > BackupManifest.CURRENT_FORMAT_VERSION) {
            throw InvalidBackupArchiveException(
                "This backup requires a newer version of Emre Gallery (format v${manifest.formatVersion})."
            )
        }
        val supportedCategories = manifest.categories.mapNotNull { BackupCategory.fromId(it) }
        if (supportedCategories.isEmpty()) {
            throw InvalidBackupArchiveException("This backup contains no supported categories to restore.")
        }
    }

    private fun swapStagedDatabasesWithRollback(
        appCtx: Context,
        validStagedDbs: Map<String, File>
    ) {
        val rollbackRecords = ArrayList<Pair<File, File?>>(validStagedDbs.size)
        try {
            for ((dbName, stagedDb) in validStagedDbs) {
                val liveDb = appCtx.getDatabasePath(dbName)
                val parent = liveDb.parentFile
                parent?.mkdirs()
                if (liveDb.isFile) {
                    checkpointDatabase(liveDb)
                }
                deleteSqliteSidecars(liveDb)

                val tmpTarget = File(parent, "$dbName.restore.tmp")
                val preRestoreBak = File(parent, "$dbName.pre_restore.bak")
                if (tmpTarget.exists()) tmpTarget.delete()
                if (preRestoreBak.exists()) preRestoreBak.delete()

                stagedDb.copyTo(tmpTarget, overwrite = true)

                val hadExisting = liveDb.exists()
                var backupFile: File? = null
                if (hadExisting) {
                    if (liveDb.renameTo(preRestoreBak)) {
                        backupFile = preRestoreBak
                    } else {
                        liveDb.copyTo(preRestoreBak, overwrite = true)
                        backupFile = preRestoreBak
                        liveDb.delete()
                    }
                }
                rollbackRecords.add(liveDb to backupFile)

                if (!tmpTarget.renameTo(liveDb)) {
                    tmpTarget.copyTo(liveDb, overwrite = true)
                    tmpTarget.delete()
                }
            }
            // All swaps succeeded: clean up pre-restore backups.
            for ((_, backupFile) in rollbackRecords) {
                runCatching { backupFile?.delete() }
            }
        } catch (t: Throwable) {
            // Roll back any databases already swapped so the user's existing data stays intact.
            for ((liveDb, backupFile) in rollbackRecords.asReversed()) {
                runCatching {
                    deleteSqliteSidecars(liveDb)
                    if (liveDb.exists()) liveDb.delete()
                    if (backupFile != null && backupFile.exists()) {
                        if (!backupFile.renameTo(liveDb)) {
                            backupFile.copyTo(liveDb, overwrite = true)
                            backupFile.delete()
                        }
                    }
                }
            }
            throw t
        }
    }

    private fun snapshotDatabaseForExport(liveDb: File, stagedDb: File) {
        // Prefer SQLite VACUUM INTO (API 30+ / SQLite 3.27+) which produces a transactionally
        // consistent, WAL-free snapshot even while other readers are active.
        val vacuumSucceeded = runCatching {
            if (stagedDb.exists()) stagedDb.delete()
            SQLiteDatabase.openDatabase(
                liveDb.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.execSQL("VACUUM INTO ?", arrayOf<Any>(stagedDb.absolutePath))
            }
            stagedDb.isFile && stagedDb.length() > 0L
        }.getOrDefault(false)

        if (vacuumSucceeded) {
            deleteSqliteSidecars(stagedDb)
            return
        }

        // Fallback for older SQLite builds: checkpoint live DB, copy main + WAL/SHM into
        // staging, then fold the WAL into the staged copy via journal_mode=DELETE.
        runCatching { stagedDb.delete() }
        deleteSqliteSidecars(stagedDb)
        checkpointDatabase(liveDb)
        liveDb.copyTo(stagedDb, overwrite = true)

        val liveWal = File("${liveDb.absolutePath}-wal")
        val liveShm = File("${liveDb.absolutePath}-shm")
        if (liveWal.isFile && liveWal.length() > 0L) {
            liveWal.copyTo(File("${stagedDb.absolutePath}-wal"), overwrite = true)
            if (liveShm.isFile) {
                liveShm.copyTo(File("${stagedDb.absolutePath}-shm"), overwrite = true)
            }
            runCatching {
                SQLiteDatabase.openDatabase(
                    stagedDb.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READWRITE
                ).use { db ->
                    db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                    db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
                }
            }
            deleteSqliteSidecars(stagedDb)
        }
    }

    private fun resetAllStoreSingletons() {
        runCatching { FaceClusterStore.resetInstanceForRestore() }
        runCatching { OcrResultStore.resetInstanceForRestore() }
        runCatching { OcrSearchIndex.resetInstanceForRestore() }
        runCatching { AiMetadataStore.resetInstanceForRestore() }
        runCatching { SemanticEmbeddingStore.resetInstanceForRestore() }
        runCatching { MediaKnowledgeStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.pkm.KnowledgeLinkStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.semantic.EmbeddingGraphCacheStore.resetInstanceForRestore() }
        runCatching { ExifMetadataCache.resetInstanceForRestore() }
        runCatching { PhotoMapLocationCache.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.data.CustomPlaceStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.metadata.UnifiedMetadataStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.metadata.MetadataUndoStore.resetInstanceForRestore() }
    }

    private fun checkpointDatabase(dbFile: File) {
        if (!dbFile.isFile) return
        runCatching {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            ).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
        }
    }

    private fun deleteSqliteSidecars(dbFile: File) {
        runCatching { File("${dbFile.absolutePath}-wal").delete() }
        runCatching { File("${dbFile.absolutePath}-shm").delete() }
        runCatching { File("${dbFile.absolutePath}-journal").delete() }
    }

    private fun databaseDiskSize(context: Context, dbName: String): Long {
        val base = context.getDatabasePath(dbName)
        var total = 0L
        if (base.isFile) total += base.length()
        val wal = File("${base.absolutePath}-wal")
        if (wal.isFile) total += wal.length()
        return total
    }

    private fun queryCountSafe(context: Context, dbName: String, sql: String): Int {
        val dbFile = context.getDatabasePath(dbName)
        if (!dbFile.isFile || dbFile.length() == 0L) return 0
        return runCatching {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.rawQuery(sql, null).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0) else 0
                }
            }
        }.getOrDefault(0)
    }

    private fun createStagingDir(context: Context, prefix: String): File {
        val root = File(context.cacheDir, "emre_backup_staging").apply { mkdirs() }
        return File(root, "${prefix}_${UUID.randomUUID()}").apply { mkdirs() }
    }

    private fun isZipArchive(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) return false
        return runCatching {
            FileInputStream(file).use { input ->
                val magic = ByteArray(4)
                val read = input.read(magic)
                read == 4 &&
                    magic[0] == 'P'.code.toByte() &&
                    magic[1] == 'K'.code.toByte() &&
                    ((magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte()) ||
                        (magic[2] == 0x05.toByte() && magic[3] == 0x06.toByte()))
            }
        }.getOrDefault(false)
    }

    private fun writeTextZipEntry(zipOut: ZipOutputStream, name: String, content: String) {
        zipOut.putNextEntry(ZipEntry(name))
        zipOut.write(content.toByteArray(Charsets.UTF_8))
        zipOut.closeEntry()
    }

    private fun writeFileZipEntry(zipOut: ZipOutputStream, name: String, file: File) {
        zipOut.putNextEntry(ZipEntry(name))
        BufferedInputStream(FileInputStream(file), BUFFER_BYTES).use { input ->
            input.copyTo(zipOut, BUFFER_BYTES)
        }
        zipOut.closeEntry()
    }

    private fun writeOutputArchive(
        context: Context,
        outputUri: Uri,
        plainZipFile: File,
        passphrase: String?
    ): Long {
        val finalStaging = if (!passphrase.isNullOrEmpty()) {
            val encFile = File(plainZipFile.parentFile, "payload.emrebak")
            FileOutputStream(encFile).use { out ->
                IntelligenceBackupCrypto.encryptFileToStream(plainZipFile, out, passphrase.toCharArray())
            }
            encFile
        } else {
            plainZipFile
        }

        val stream = runCatching { context.contentResolver.openOutputStream(outputUri, "wt") }.getOrNull()
            ?: context.contentResolver.openOutputStream(outputUri)
            ?: throw IllegalStateException("Unable to open destination file for writing.")
        stream.use { dest ->
            BufferedInputStream(FileInputStream(finalStaging), BUFFER_BYTES).use { src ->
                src.copyTo(dest, BUFFER_BYTES)
            }
            dest.flush()
        }
        return finalStaging.length()
    }

    private fun copyInputToTempFile(context: Context, inputUri: Uri, stagingDir: File): File {
        val dest = File(stagingDir, "input.emrebak")
        val input = context.contentResolver.openInputStream(inputUri)
            ?: throw InvalidBackupArchiveException("Unable to open selected backup file.")
        input.use { src ->
            BufferedOutputStream(FileOutputStream(dest), BUFFER_BYTES).use { out ->
                src.copyTo(out, BUFFER_BYTES)
            }
        }
        if (dest.length() == 0L) {
            throw InvalidBackupArchiveException("Selected backup file is empty.")
        }
        return dest
    }

    private fun readZipTextEntry(zipFile: File, entryName: String): String? {
        return runCatching {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile), BUFFER_BYTES)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name == entryName) {
                        return zis.readBytes().toString(Charsets.UTF_8)
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
                null
            }
        }.getOrElse {
            throw InvalidBackupArchiveException("File is not a valid Emre Gallery backup archive.", it)
        }
    }

    private fun extractZipSafely(zipFile: File, destDir: File) {
        val destCanonical = destDir.canonicalPath + File.separator
        try {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile), BUFFER_BYTES)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val outFile = File(destDir, entry.name)
                    val outCanonical = outFile.canonicalPath
                    if (!outCanonical.startsWith(destCanonical)) {
                        throw InvalidBackupArchiveException("Unsafe path inside backup archive: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        BufferedOutputStream(FileOutputStream(outFile), BUFFER_BYTES).use { out ->
                            zis.copyTo(out, BUFFER_BYTES)
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (e: InvalidBackupArchiveException) {
            throw e
        } catch (t: Throwable) {
            throw InvalidBackupArchiveException("Failed to extract backup archive.", t)
        }
    }
}
