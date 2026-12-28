package com.amresalehin.emregallery.studio.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.preferences.MediaCollectionsPreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipOutputStream

/**
 * Orchestrates WAL-safe database snapshotting, fingerprint generation, and `.emrebak` archive export.
 */
internal object BackupExportOrchestrator {

    suspend fun exportBackup(
        context: Context,
        outputUri: Uri,
        currentMedia: List<MediaItem>,
        options: BackupOptions,
        onProgress: (BackupProgress) -> Unit = {}
    ): BackupExportResult = withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val categories = options.categories
            require(categories.isNotEmpty()) { "Select at least one category to back up." }
            if (categories.any { it.requiresEncryption } && options.passphrase.isNullOrEmpty()) {
                throw IllegalArgumentException("Locked Folder Vault backups must be encrypted with a passphrase.")
            }

            val stagingDir = BackupArchiveIo.createStagingDir(appCtx, "export")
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
                        Triple(dbName, liveDb, BackupDatabaseSwapHelper.databaseDiskSize(appCtx, dbName).coerceAtLeast(1L))
                    } else null
                }
                val totalSnapshotBytes = existingDbs.sumOf { it.third }.coerceAtLeast(1L)
                var snapshottedBytes = 0L
                for ((dbName, liveDb, dbWeightBytes) in existingDbs) {
                    val startFrac = 0.02f + 0.33f * (snapshottedBytes.toFloat() / totalSnapshotBytes)
                    onProgress(BackupProgress("Snapshotting $dbName…", startFrac))
                    val stagedDb = File(stagingDir, dbName)
                    BackupDatabaseSwapHelper.snapshotDatabaseForExport(liveDb, stagedDb)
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
                        put("people", BackupDatabaseSwapHelper.queryCountSafe(appCtx, "face_index.db", "SELECT COUNT(*) FROM people WHERE TRIM(display_name) != ''"))
                        put("faces", BackupDatabaseSwapHelper.queryCountSafe(appCtx, "face_index.db", "SELECT COUNT(*) FROM faces"))
                    }
                    if (BackupCategory.OCR in categories) {
                        put("ocr", BackupDatabaseSwapHelper.queryCountSafe(appCtx, "ocr_search.db", "SELECT COUNT(*) FROM ocr_search_documents"))
                    }
                    if (BackupCategory.AI_METADATA in categories) {
                        put("ai", BackupDatabaseSwapHelper.queryCountSafe(appCtx, "emre_ai_metadata.db", "SELECT COUNT(*) FROM ai_media_analysis WHERE status = 'completed'"))
                    }
                    if (BackupCategory.SEMANTIC in categories) {
                        put("semantic", BackupDatabaseSwapHelper.queryCountSafe(appCtx, "emre_semantic_embeddings.db", "SELECT COUNT(DISTINCT media_uri) FROM semantic_embeddings"))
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
                ZipOutputStream(BufferedOutputStream(FileOutputStream(plainZipFile), BackupArchiveIo.BUFFER_BYTES)).use { zipOut ->
                    BackupArchiveIo.writeBytesZipEntry(zipOut, BackupArchiveIo.MANIFEST_ENTRY, manifestBytes)
                    zippedBytes += manifestBytes.size
                    BackupArchiveIo.writeBytesZipEntry(zipOut, BackupArchiveIo.MEDIA_MANIFEST_ENTRY, mediaManifestBytes)
                    zippedBytes += mediaManifestBytes.size
                    if (collectionsBytes != null) {
                        BackupArchiveIo.writeBytesZipEntry(zipOut, BackupArchiveIo.COLLECTIONS_ENTRY, collectionsBytes)
                        zippedBytes += collectionsBytes.size
                    }
                    if (customPlacesBytes != null) {
                        BackupArchiveIo.writeBytesZipEntry(zipOut, BackupArchiveIo.CUSTOM_PLACES_ENTRY, customPlacesBytes)
                        zippedBytes += customPlacesBytes.size
                    }
                    if (appSettingsBytes != null) {
                        BackupArchiveIo.writeBytesZipEntry(zipOut, BackupExpandedDataHelper.APP_SETTINGS_ENTRY, appSettingsBytes)
                        zippedBytes += appSettingsBytes.size
                    }
                    for ((dbName, dbFile) in stagedDbFiles) {
                        val baseZipped = zippedBytes
                        BackupArchiveIo.writeFileZipEntry(zipOut, "$BackupArchiveIo.DATABASES_PREFIX$dbName", dbFile) { fileBytes ->
                            val frac = 0.42f + 0.30f * ((baseZipped + fileBytes).toFloat() / totalZipInputBytes).coerceIn(0f, 1f)
                            onProgress(BackupProgress("Compressing $dbName…", frac))
                        }
                        zippedBytes += dbFile.length()
                    }
                    for ((entryName, srcFile) in extraFileSpecs) {
                        val baseZipped = zippedBytes
                        BackupArchiveIo.writeFileZipEntry(zipOut, entryName, srcFile) { fileBytes ->
                            val frac = 0.42f + 0.30f * ((baseZipped + fileBytes).toFloat() / totalZipInputBytes).coerceIn(0f, 1f)
                            onProgress(BackupProgress("Compressing ${srcFile.name}…", frac))
                        }
                        zippedBytes += srcFile.length()
                    }
                }

                // Stream plain or encrypted payload directly to destination SAF Uri with byte-level progress.
                val writeStageLabel = if (encrypted) "Encrypting & writing backup…" else "Writing backup file…"
                onProgress(BackupProgress(writeStageLabel, 0.72f))
                val bytesWritten = BackupArchiveIo.writeOutputArchive(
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
                stagingDir.deleteRecursively()
            }
    }
}
