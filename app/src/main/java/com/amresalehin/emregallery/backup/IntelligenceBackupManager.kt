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
import com.amresalehin.emregallery.knowledge.KnowledgeGraphStore
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticEmbeddingStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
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
    private const val DATABASES_PREFIX = "databases/"
    private const val BUFFER_BYTES = 64 * 1024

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
        val aiCount = queryCountSafe(appCtx, "emre_ai_metadata.db", "SELECT COUNT(*) FROM ai_media_analysis")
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
    ): BackupExportResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val categories = options.categories
        require(categories.isNotEmpty()) { "Select at least one category to back up." }

        val stagingDir = createStagingDir(appCtx, "export")
        try {
            onProgress(BackupProgress("Preparing local databases…", 0.1f))
            val stagedDbFiles = LinkedHashMap<String, File>()
            val referencedUris = LinkedHashSet<String>()

            // Checkpoint WAL journals and copy each selected database to staging.
            val dbNamesToExport = categories.flatMap { it.dbFileNames }.distinct()
            for ((idx, dbName) in dbNamesToExport.withIndex()) {
                val liveDb = appCtx.getDatabasePath(dbName)
                if (!liveDb.isFile || liveDb.length() == 0L) continue
                checkpointDatabase(liveDb)
                val stagedDb = File(stagingDir, dbName)
                liveDb.copyTo(stagedDb, overwrite = true)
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
                    put("ai", queryCountSafe(appCtx, "emre_ai_metadata.db", "SELECT COUNT(*) FROM ai_media_analysis"))
                }
                if (BackupCategory.SEMANTIC in categories) {
                    put("semantic", queryCountSafe(appCtx, "emre_semantic_embeddings.db", "SELECT COUNT(DISTINCT media_uri) FROM semantic_embeddings"))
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
            stagingDir.deleteRecursively()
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
        passphrase: String? = null
    ): BackupPreview = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val stagingDir = createStagingDir(appCtx, "inspect")
        try {
            val copiedInput = copyInputToTempFile(appCtx, inputUri, stagingDir)
            val isEncrypted = IntelligenceBackupCrypto.isEncryptedFile(copiedInput)
            val plainZip = if (isEncrypted) {
                if (passphrase.isNullOrEmpty()) throw BackupPassphraseRequiredException()
                val decrypted = File(stagingDir, "decrypted.zip")
                IntelligenceBackupCrypto.decryptFileToFile(copiedInput, decrypted, passphrase.toCharArray())
                decrypted
            } else {
                copiedInput
            }

            val manifestJson = readZipTextEntry(plainZip, MANIFEST_ENTRY)
                ?: throw InvalidBackupArchiveException("Backup file is missing manifest.json.")
            val manifest = runCatching { BackupJsonCodec.decodeManifest(manifestJson) }
                .getOrElse { throw InvalidBackupArchiveException("Invalid backup manifest.", it) }

            BackupPreview(
                manifest = manifest,
                isEncrypted = isEncrypted,
                archiveSizeBytes = copiedInput.length()
            )
        } finally {
            stagingDir.deleteRecursively()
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
    ): BackupRestoreResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val stagingDir = createStagingDir(appCtx, "restore")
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

            // Extract archive entries into staging.
            onProgress(BackupProgress("Extracting snapshot…", 0.32f))
            val extractedDir = File(stagingDir, "extracted").apply { mkdirs() }
            extractZipSafely(plainZip, extractedDir)

            val manifestFile = File(extractedDir, MANIFEST_ENTRY)
            if (!manifestFile.isFile) {
                throw InvalidBackupArchiveException("Backup archive is missing manifest.json.")
            }
            val manifest = BackupJsonCodec.decodeManifest(manifestFile.readText(Charsets.UTF_8))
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
                if (remapResult.uriMap.isNotEmpty()) {
                    BackupDatabaseRewriter.rewriteStagedDatabase(stagedDb, dbName, remapResult.uriMap)
                }
                validStagedDbs[dbName] = stagedDb
                val frac = 0.50f + 0.30f * ((idx + 1).toFloat() / dbNamesToRestore.size.coerceAtLeast(1))
                onProgress(BackupProgress("Remapping $dbName…", frac))
            }

            // Close and reset all live SQLite store singletons so no open descriptors remain.
            onProgress(BackupProgress("Applying restored databases…", 0.84f))
            resetAllStoreSingletons()

            for ((dbName, stagedDb) in validStagedDbs) {
                val liveDb = appCtx.getDatabasePath(dbName)
                liveDb.parentFile?.mkdirs()
                deleteSqliteSidecars(liveDb)
                val tmpTarget = File(liveDb.parentFile, "$dbName.restore.tmp")
                stagedDb.copyTo(tmpTarget, overwrite = true)
                if (liveDb.exists()) liveDb.delete()
                if (!tmpTarget.renameTo(liveDb)) {
                    tmpTarget.copyTo(liveDb, overwrite = true)
                    tmpTarget.delete()
                }
            }

            // Restore user collections if selected and present.
            var collectionsRestored = false
            val collectionsFile = File(extractedDir, COLLECTIONS_ENTRY)
            if (BackupCategory.COLLECTIONS in effectiveCategories && collectionsFile.isFile) {
                onProgress(BackupProgress("Restoring albums & curation…", 0.94f))
                val decoded = BackupJsonCodec.decodeCollections(collectionsFile.readText(Charsets.UTF_8))
                val remapped = BackupJsonCodec.remapCollections(decoded, remapResult.uriMap)
                val prefs = MediaCollectionsPreferencesManager(appCtx)
                prefs.restoreSnapshot(remapped, replaceExisting = (restoreMode == RestoreMode.REPLACE))
                collectionsRestored = true
            }

            // Invalidate cold-start indexing counts cache and notify observers so UI refreshes immediately.
            runCatching { com.amresalehin.emregallery.ui.IndexingStatusCountsCache.clear(appCtx) }
            runCatching { AiStoreEvents.notifyMediaUpdated() }
            runCatching { com.amresalehin.emregallery.face.FaceStoreEvents.notifyAllUpdated() }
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

    private fun resetAllStoreSingletons() {
        runCatching { FaceClusterStore.resetInstanceForRestore() }
        runCatching { OcrResultStore.resetInstanceForRestore() }
        runCatching { AiMetadataStore.resetInstanceForRestore() }
        runCatching { SemanticEmbeddingStore.resetInstanceForRestore() }
        runCatching { MediaKnowledgeStore.resetInstanceForRestore() }
        runCatching { KnowledgeGraphStore.resetInstanceForRestore() }
        runCatching { ExifMetadataCache.resetInstanceForRestore() }
        runCatching { PhotoMapLocationCache.resetInstanceForRestore() }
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
        return File(root, "${prefix}_${System.currentTimeMillis()}").apply { mkdirs() }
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

        val stream = context.contentResolver.openOutputStream(outputUri, "wt")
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
