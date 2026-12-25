package com.amresalehin.emregallery.studio.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.ask.AiStoreEvents
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.core.preferences.MediaCollectionsPreferencesManager
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.intelligence.ocr.OcrResultStore
import com.amresalehin.emregallery.intelligence.ocr.OcrSearchIndex
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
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
    private const val PROGRESS_EMIT_BYTES = 256L * 1024L
    private const val MAX_TEXT_ENTRY_BYTES = 4 * 1024 * 1024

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
            catBytes += BackupExpandedDataHelper.computeCategoryExtraBytes(appCtx, cat)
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
            if (categories.any { it.requiresEncryption } && options.passphrase.isNullOrEmpty()) {
                throw IllegalArgumentException("Locked Folder Vault backups must be encrypted with a passphrase.")
            }

            activeOperations.incrementAndGet()
            val stagingDir = try {
                createStagingDir(appCtx, "export")
            } catch (t: Throwable) {
                activeOperations.decrementAndGet()
                throw t
            }
            try {
                onProgress(BackupProgress("Preparing local databases…", 0.02f))
                val stagedDbFiles = LinkedHashMap<String, File>()
                val referencedUris = LinkedHashSet<String>()

                // Create WAL-safe, self-contained SQLite snapshots of each selected database,
                // weighted by actual disk size so large databases accurately drive progress.
                val dbNamesToExport = categories.flatMap { it.dbFileNames }.distinct()
                val existingDbs = dbNamesToExport.mapNotNull { dbName ->
                    val liveDb = appCtx.getDatabasePath(dbName)
                    if (liveDb.isFile && liveDb.length() > 0L) {
                        Triple(dbName, liveDb, databaseDiskSize(appCtx, dbName).coerceAtLeast(1L))
                    } else null
                }
                val totalSnapshotBytes = existingDbs.sumOf { it.third }.coerceAtLeast(1L)
                var snapshottedBytes = 0L
                for ((dbName, liveDb, dbWeightBytes) in existingDbs) {
                    val startFrac = 0.02f + 0.33f * (snapshottedBytes.toFloat() / totalSnapshotBytes)
                    onProgress(BackupProgress("Snapshotting $dbName…", startFrac))
                    val stagedDb = File(stagingDir, dbName)
                    snapshotDatabaseForExport(liveDb, stagedDb)
                    if (!BackupDatabaseRewriter.validateSqliteFile(stagedDb)) {
                        stagedDb.delete()
                        throw IllegalStateException("Local database '$dbName' could not be snapshotted cleanly.")
                    }
                    stagedDbFiles[dbName] = stagedDb
                    referencedUris.addAll(BackupDatabaseRewriter.collectReferencedUris(stagedDb, dbName))
                    snapshottedBytes += dbWeightBytes
                    val doneFrac = 0.02f + 0.33f * (snapshottedBytes.toFloat() / totalSnapshotBytes)
                    onProgress(BackupProgress("Snapshotting $dbName…", doneFrac))
                }

                // Read user collections if selected.
                val collectionsSnapshot = if (BackupCategory.COLLECTIONS in categories) {
                    onProgress(BackupProgress("Reading albums & curation…", 0.36f))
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
                    com.amresalehin.emregallery.gallery.map.CustomPlaceStore.getInstance(appCtx)
                } else null
                val customPlacesCount = customPlacesStore?.getPlaces()?.size ?: 0
                val customPlacesJson = if (customPlacesStore != null && customPlacesCount > 0) {
                    customPlacesStore.exportPlacesJson()
                } else null

                val appSettingsJson = if (BackupCategory.SETTINGS_AND_WORKFLOWS in categories) {
                    onProgress(BackupProgress("Reading settings & workflows…", 0.37f))
                    BackupExpandedDataHelper.exportAppSettingsJson(appCtx, referencedUris)
                } else null
                val extraFileSpecs = BackupExpandedDataHelper.collectCategoryFileSpecs(appCtx, categories)

                // Build portable media fingerprints for all referenced URIs found in currentMedia.
                onProgress(BackupProgress("Building portable media fingerprints…", 0.39f))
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
                    if (BackupCategory.SETTINGS_AND_WORKFLOWS in categories) {
                        put("workflows", BackupExpandedDataHelper.countWorkflowFiles(appCtx))
                    }
                    if (BackupCategory.TRANSCRIPTS_AND_TIMELINE in categories) {
                        put("transcripts", BackupExpandedDataHelper.countTranscriptEntries(appCtx))
                        put("timeline_files", BackupExpandedDataHelper.countTimelineFiles(appCtx))
                    }
                    if (BackupCategory.LOCKED_VAULT in categories) {
                        put("locked_vault_files", BackupExpandedDataHelper.countLockedVaultFiles(appCtx))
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

                // Assemble plain ZIP into staging with true byte-level compression progress.
                onProgress(BackupProgress("Compressing archive…", 0.42f))
                val manifestBytes = BackupJsonCodec.encodeManifest(manifest).toByteArray(Charsets.UTF_8)
                val mediaManifestBytes = BackupJsonCodec.encodeMediaFingerprints(fingerprints).toByteArray(Charsets.UTF_8)
                val collectionsBytes = collectionsSnapshot?.let { BackupJsonCodec.encodeCollections(it).toByteArray(Charsets.UTF_8) }
                val customPlacesBytes = customPlacesJson?.toByteArray(Charsets.UTF_8)
                val appSettingsBytes = appSettingsJson?.toByteArray(Charsets.UTF_8)
                val totalZipInputBytes = (
                    manifestBytes.size.toLong() +
                        mediaManifestBytes.size.toLong() +
                        (collectionsBytes?.size?.toLong() ?: 0L) +
                        (customPlacesBytes?.size?.toLong() ?: 0L) +
                        (appSettingsBytes?.size?.toLong() ?: 0L) +
                        stagedDbFiles.values.sumOf { it.length() } +
                        extraFileSpecs.sumOf { it.second.length() }
                    ).coerceAtLeast(1L)
                var zippedBytes = 0L

                val plainZipFile = File(stagingDir, "payload.zip")
                ZipOutputStream(BufferedOutputStream(FileOutputStream(plainZipFile), BUFFER_BYTES)).use { zipOut ->
                    writeBytesZipEntry(zipOut, MANIFEST_ENTRY, manifestBytes)
                    zippedBytes += manifestBytes.size
                    writeBytesZipEntry(zipOut, MEDIA_MANIFEST_ENTRY, mediaManifestBytes)
                    zippedBytes += mediaManifestBytes.size
                    if (collectionsBytes != null) {
                        writeBytesZipEntry(zipOut, COLLECTIONS_ENTRY, collectionsBytes)
                        zippedBytes += collectionsBytes.size
                    }
                    if (customPlacesBytes != null) {
                        writeBytesZipEntry(zipOut, CUSTOM_PLACES_ENTRY, customPlacesBytes)
                        zippedBytes += customPlacesBytes.size
                    }
                    if (appSettingsBytes != null) {
                        writeBytesZipEntry(zipOut, BackupExpandedDataHelper.APP_SETTINGS_ENTRY, appSettingsBytes)
                        zippedBytes += appSettingsBytes.size
                    }
                    for ((dbName, dbFile) in stagedDbFiles) {
                        val baseZipped = zippedBytes
                        writeFileZipEntry(zipOut, "$DATABASES_PREFIX$dbName", dbFile) { fileBytes ->
                            val frac = 0.42f + 0.30f * ((baseZipped + fileBytes).toFloat() / totalZipInputBytes).coerceIn(0f, 1f)
                            onProgress(BackupProgress("Compressing $dbName…", frac))
                        }
                        zippedBytes += dbFile.length()
                    }
                    for ((entryName, srcFile) in extraFileSpecs) {
                        val baseZipped = zippedBytes
                        writeFileZipEntry(zipOut, entryName, srcFile) { fileBytes ->
                            val frac = 0.42f + 0.30f * ((baseZipped + fileBytes).toFloat() / totalZipInputBytes).coerceIn(0f, 1f)
                            onProgress(BackupProgress("Compressing ${srcFile.name}…", frac))
                        }
                        zippedBytes += srcFile.length()
                    }
                }

                // Stream plain or encrypted payload directly to destination SAF Uri with byte-level progress.
                val writeStageLabel = if (encrypted) "Encrypting & writing backup…" else "Writing backup file…"
                onProgress(BackupProgress(writeStageLabel, 0.72f))
                val bytesWritten = writeOutputArchive(
                    context = appCtx,
                    outputUri = outputUri,
                    plainZipFile = plainZipFile,
                    passphrase = options.passphrase
                ) { processed, total ->
                    val frac = 0.72f + 0.27f * (processed.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
                    onProgress(BackupProgress(writeStageLabel, frac))
                }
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
            onProgress(BackupProgress("Reading backup file…", 0.02f))
            val copiedInput = copyInputToTempFile(appCtx, inputUri, stagingDir) { copied, total ->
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

            if (!isZipArchive(plainZip)) {
                throw InvalidBackupArchiveException("Selected file is not a valid Emre Gallery backup (.emrebak).")
            }

            onProgress(BackupProgress("Reading backup manifest…", 0.90f))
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
                onProgress(BackupProgress("Reading backup archive…", 0.02f))
                val copiedInput = copyInputToTempFile(appCtx, inputUri, stagingDir) { copied, total ->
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

                if (!isZipArchive(plainZip)) {
                    throw InvalidBackupArchiveException("Selected file is not a valid Emre Gallery backup (.emrebak).")
                }

                // Extract archive entries into staging with true compressed-byte progress.
                val extractStart = if (isEncrypted) 0.32f else 0.18f
                val extractSpan = 0.50f - extractStart
                onProgress(BackupProgress("Extracting snapshot…", extractStart))
                val extractedDir = File(stagingDir, "extracted").apply { mkdirs() }
                extractZipSafely(plainZip, extractedDir) { compressedRead, compressedTotal ->
                    val ratio = (compressedRead.toFloat() / compressedTotal.coerceAtLeast(1L)).coerceIn(0f, 1f)
                    onProgress(BackupProgress("Extracting snapshot…", extractStart + extractSpan * ratio))
                }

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
                onProgress(BackupProgress("Matching media library on this device…", 0.52f))
                val fingerprintsFile = File(extractedDir, MEDIA_MANIFEST_ENTRY)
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
                    processedDbBytes += dbWeightBytes
                    val doneFrac = 0.56f + 0.30f * (processedDbBytes.toFloat() / totalDbBytes)
                    onProgress(BackupProgress("$stageVerb $dbName…", doneFrac))
                }

                // Pre-validate and decode JSON payloads BEFORE touching any live databases so
                // corrupt collections or custom places fail cleanly without half-restoring state.
                val collectionsFile = File(extractedDir, COLLECTIONS_ENTRY)
                val remappedCollections = if (BackupCategory.COLLECTIONS in effectiveCategories && collectionsFile.isFile) {
                    val decoded = runCatching {
                        BackupJsonCodec.decodeCollections(collectionsFile.readText(Charsets.UTF_8))
                    }.getOrElse {
                        throw InvalidBackupArchiveException("Backup archive contains invalid collections.json.", it)
                    }
                    BackupJsonCodec.remapCollections(decoded, remapResult.uriMap)
                } else null

                val customPlacesFile = File(extractedDir, CUSTOM_PLACES_ENTRY)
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
                    resetAllStoreSingletons()

                    swapStagedDatabasesWithRollback(appCtx, validStagedDbs) { swappedCount, totalCount ->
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
                    cachedLocalSummary = null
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

    private data class DbRollbackRecord(
        val liveDb: File,
        val backupFile: File?,
        val walBackupFile: File?,
        val shmBackupFile: File?
    )

    private fun swapStagedDatabasesWithRollback(
        appCtx: Context,
        validStagedDbs: Map<String, File>,
        onDatabaseSwapped: (swappedCount: Int, totalCount: Int) -> Unit = { _, _ -> }
    ) {
        val rollbackRecords = ArrayList<DbRollbackRecord>(validStagedDbs.size)
        val totalDbs = validStagedDbs.size
        var swappedCount = 0
        try {
            for ((dbName, stagedDb) in validStagedDbs) {
                val liveDb = appCtx.getDatabasePath(dbName)
                val parent = liveDb.parentFile
                parent?.mkdirs()
                val checkpointed = if (liveDb.isFile) checkpointDatabase(liveDb) else true

                val tmpTarget = File(parent, "$dbName.restore.tmp")
                val preRestoreBak = File(parent, "$dbName.pre_restore.bak")
                val preRestoreWal = File(parent, "$dbName.pre_restore.bak-wal")
                val preRestoreShm = File(parent, "$dbName.pre_restore.bak-shm")
                if (tmpTarget.exists()) tmpTarget.delete()
                if (preRestoreBak.exists()) preRestoreBak.delete()
                if (preRestoreWal.exists()) preRestoreWal.delete()
                if (preRestoreShm.exists()) preRestoreShm.delete()

                stagedDb.copyTo(tmpTarget, overwrite = true)

                // Preserve any remaining non-empty WAL/SHM sidecars before deleting live sidecars
                // so a partial or busy checkpoint can never destroy uncheckpointed data on rollback.
                val liveWal = File("${liveDb.absolutePath}-wal")
                val liveShm = File("${liveDb.absolutePath}-shm")
                var walBackup: File? = null
                var shmBackup: File? = null
                if (!checkpointed || (liveWal.isFile && liveWal.length() > 0L)) {
                    if (liveWal.isFile && liveWal.length() > 0L) {
                        if (liveWal.renameTo(preRestoreWal)) {
                            walBackup = preRestoreWal
                        } else {
                            liveWal.copyTo(preRestoreWal, overwrite = true)
                            walBackup = preRestoreWal
                        }
                    }
                    if (liveShm.isFile) {
                        if (liveShm.renameTo(preRestoreShm)) {
                            shmBackup = preRestoreShm
                        } else {
                            liveShm.copyTo(preRestoreShm, overwrite = true)
                            shmBackup = preRestoreShm
                        }
                    }
                }
                deleteSqliteSidecars(liveDb)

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
                rollbackRecords.add(DbRollbackRecord(liveDb, backupFile, walBackup, shmBackup))

                if (!tmpTarget.renameTo(liveDb)) {
                    tmpTarget.copyTo(liveDb, overwrite = true)
                    tmpTarget.delete()
                }
                swappedCount++
                onDatabaseSwapped(swappedCount, totalDbs)
            }
            // All swaps succeeded: clean up pre-restore backups and sidecar backups.
            for (rec in rollbackRecords) {
                runCatching { rec.backupFile?.delete() }
                runCatching { rec.walBackupFile?.delete() }
                runCatching { rec.shmBackupFile?.delete() }
            }
        } catch (t: Throwable) {
            // Roll back any databases already swapped so the user's existing data stays intact.
            for (rec in rollbackRecords.asReversed()) {
                runCatching {
                    deleteSqliteSidecars(rec.liveDb)
                    if (rec.liveDb.exists()) rec.liveDb.delete()
                    if (rec.backupFile != null && rec.backupFile.exists()) {
                        if (!rec.backupFile.renameTo(rec.liveDb)) {
                            rec.backupFile.copyTo(rec.liveDb, overwrite = true)
                            rec.backupFile.delete()
                        }
                    }
                    if (rec.walBackupFile != null && rec.walBackupFile.exists()) {
                        val liveWal = File("${rec.liveDb.absolutePath}-wal")
                        if (!rec.walBackupFile.renameTo(liveWal)) {
                            rec.walBackupFile.copyTo(liveWal, overwrite = true)
                            rec.walBackupFile.delete()
                        }
                    }
                    if (rec.shmBackupFile != null && rec.shmBackupFile.exists()) {
                        val liveShm = File("${rec.liveDb.absolutePath}-shm")
                        if (!rec.shmBackupFile.renameTo(liveShm)) {
                            rec.shmBackupFile.copyTo(liveShm, overwrite = true)
                            rec.shmBackupFile.delete()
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
                runCatching { db.rawQuery("PRAGMA busy_timeout = 10000", null).use { it.moveToFirst() } }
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
        runCatching { com.amresalehin.emregallery.core.catalog.MediaNoteStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.pkm.vault.KnowledgeLinkStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.intelligence.graph.KnowledgeGraphStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.pkm.vault.VaultWorkspaceStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.intelligence.semantic.EmbeddingGraphCacheStore.resetInstanceForRestore() }
        runCatching { ExifMetadataCache.resetInstanceForRestore() }
        runCatching { PhotoMapLocationCache.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.gallery.map.CustomPlaceStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.studio.metadata.UnifiedMetadataStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.studio.metadata.MetadataUndoStore.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.files.explorer.FileExplorerDatabase.resetInstanceForRestore() }
        runCatching { com.amresalehin.emregallery.core.catalog.MediaColorPaletteStore.resetInstanceForRestore() }
    }

    private fun checkpointDatabase(dbFile: File): Boolean {
        if (!dbFile.isFile) return true
        return runCatching {
            SQLiteDatabase.openDatabase(
                dbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            ).use { db ->
                runCatching { db.rawQuery("PRAGMA busy_timeout = 10000", null).use { it.moveToFirst() } }
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
                    cursor.moveToFirst() && cursor.getInt(0) == 0
                }
            }
        }.getOrDefault(false)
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

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            bytesWritten += len
        }
    }

    private class CountingInputStream(
        input: InputStream,
        private val onBytesRead: (Long) -> Unit
    ) : FilterInputStream(input) {
        private var totalRead: Long = 0L
        private var lastEmitted: Long = 0L

        override fun read(): Int {
            val b = `in`.read()
            if (b != -1) {
                totalRead++
                maybeEmit()
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = `in`.read(b, off, len)
            if (count > 0) {
                totalRead += count
                maybeEmit()
            }
            return count
        }

        private fun maybeEmit() {
            if (totalRead - lastEmitted >= PROGRESS_EMIT_BYTES) {
                lastEmitted = totalRead
                onBytesRead(totalRead)
            }
        }
    }

    private fun writeBytesZipEntry(zipOut: ZipOutputStream, name: String, bytes: ByteArray) {
        zipOut.putNextEntry(ZipEntry(name))
        zipOut.write(bytes)
        zipOut.closeEntry()
    }

    private fun writeFileZipEntry(
        zipOut: ZipOutputStream,
        name: String,
        file: File,
        onBytesRead: (Long) -> Unit = {}
    ) {
        zipOut.putNextEntry(ZipEntry(name))
        var copied = 0L
        var lastEmitted = 0L
        val buffer = ByteArray(BUFFER_BYTES)
        BufferedInputStream(FileInputStream(file), BUFFER_BYTES).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                zipOut.write(buffer, 0, read)
                copied += read
                if (copied - lastEmitted >= PROGRESS_EMIT_BYTES) {
                    lastEmitted = copied
                    onBytesRead(copied)
                }
            }
        }
        onBytesRead(copied)
        zipOut.closeEntry()
    }

    private fun writeOutputArchive(
        context: Context,
        outputUri: Uri,
        plainZipFile: File,
        passphrase: String?,
        onBytesProcessed: (processedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Long {
        val stream = runCatching { context.contentResolver.openOutputStream(outputUri, "wt") }.getOrNull()
            ?: context.contentResolver.openOutputStream(outputUri)
            ?: throw IllegalStateException("Unable to open destination file for writing.")
        val countingOut = CountingOutputStream(stream)
        countingOut.use { dest ->
            if (!passphrase.isNullOrEmpty()) {
                // Stream AES-256-GCM encryption directly to destination without creating a second
                // full-size staging file on cache storage.
                IntelligenceBackupCrypto.encryptFileToStream(
                    plainZipFile = plainZipFile,
                    outputStream = dest,
                    passphrase = passphrase.toCharArray(),
                    onBytesProcessed = onBytesProcessed
                )
            } else {
                val totalBytes = plainZipFile.length().coerceAtLeast(1L)
                var copied = 0L
                var lastEmitted = 0L
                val buffer = ByteArray(BUFFER_BYTES)
                BufferedInputStream(FileInputStream(plainZipFile), BUFFER_BYTES).use { src ->
                    while (true) {
                        val read = src.read(buffer)
                        if (read == -1) break
                        dest.write(buffer, 0, read)
                        copied += read
                        if (copied - lastEmitted >= PROGRESS_EMIT_BYTES) {
                            lastEmitted = copied
                            onBytesProcessed(copied.coerceAtMost(totalBytes), totalBytes)
                        }
                    }
                }
                onBytesProcessed(totalBytes, totalBytes)
            }
            dest.flush()
        }
        return countingOut.bytesWritten
    }

    private fun resolveInputSizeBytes(context: Context, inputUri: Uri): Long {
        val afdSize = runCatching {
            context.contentResolver.openAssetFileDescriptor(inputUri, "r")?.use { it.length }
        }.getOrNull()
        if (afdSize != null && afdSize > 0L) return afdSize
        val colSize = runCatching {
            context.contentResolver.query(inputUri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            }
        }.getOrNull()
        return if (colSize != null && colSize > 0L) colSize else -1L
    }

    private fun copyInputToTempFile(
        context: Context,
        inputUri: Uri,
        stagingDir: File,
        onBytesCopied: (copiedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): File {
        val dest = File(stagingDir, "input.emrebak")
        val totalBytes = resolveInputSizeBytes(context, inputUri)
        val input = context.contentResolver.openInputStream(inputUri)
            ?: throw InvalidBackupArchiveException("Unable to open selected backup file.")
        var copied = 0L
        var lastEmitted = 0L
        val buffer = ByteArray(BUFFER_BYTES)
        input.use { src ->
            BufferedOutputStream(FileOutputStream(dest), BUFFER_BYTES).use { out ->
                while (true) {
                    val read = src.read(buffer)
                    if (read == -1) break
                    out.write(buffer, 0, read)
                    copied += read
                    if (copied - lastEmitted >= PROGRESS_EMIT_BYTES) {
                        lastEmitted = copied
                        onBytesCopied(copied, totalBytes)
                    }
                }
            }
        }
        if (dest.length() == 0L) {
            throw InvalidBackupArchiveException("Selected backup file is empty.")
        }
        onBytesCopied(dest.length(), if (totalBytes > 0L) totalBytes else dest.length())
        return dest
    }

    private fun readZipTextEntry(zipFile: File, entryName: String): String? {
        return runCatching {
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile), BUFFER_BYTES)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name == entryName) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val read = zis.read(buf)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_TEXT_ENTRY_BYTES) {
                                throw InvalidBackupArchiveException("Backup metadata entry '$entryName' exceeds maximum allowed size.")
                            }
                            out.write(buf, 0, read)
                        }
                        return out.toString(Charsets.UTF_8.name())
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
                null
            }
        }.getOrElse { err ->
            if (err is InvalidBackupArchiveException) throw err
            throw InvalidBackupArchiveException("File is not a valid Emre Gallery backup archive.", err)
        }
    }

    private fun extractZipSafely(
        zipFile: File,
        destDir: File,
        onCompressedBytesRead: (readBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ) {
        val destCanonical = destDir.canonicalPath + File.separator
        val totalZipBytes = zipFile.length().coerceAtLeast(1L)
        try {
            val countingIn = CountingInputStream(FileInputStream(zipFile)) { readBytes ->
                onCompressedBytesRead(readBytes.coerceAtMost(totalZipBytes), totalZipBytes)
            }
            ZipInputStream(BufferedInputStream(countingIn, BUFFER_BYTES)).use { zis ->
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
            onCompressedBytesRead(totalZipBytes, totalZipBytes)
        } catch (e: InvalidBackupArchiveException) {
            throw e
        } catch (t: Throwable) {
            throw InvalidBackupArchiveException("Failed to extract backup archive.", t)
        }
    }
}
