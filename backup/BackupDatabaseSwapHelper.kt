package com.amresalehin.emregallery.studio.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.intelligence.ocr.OcrResultStore
import com.amresalehin.emregallery.intelligence.ocr.OcrSearchIndex
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticEmbeddingStore
import java.io.File

/**
 * WAL-safe SQLite snapshotting, atomic rollback-protected database swapping, and singleton resets.
 */
internal object BackupDatabaseSwapHelper {

    private data class DbRollbackRecord(
        val liveDb: File,
        val backupFile: File?,
        val walBackupFile: File?,
        val shmBackupFile: File?
    )

    fun swapStagedDatabasesWithRollback(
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

    fun snapshotDatabaseForExport(liveDb: File, stagedDb: File) {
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

    fun resetAllStoreSingletons() {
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

    fun databaseDiskSize(context: Context, dbName: String): Long {
        val base = context.getDatabasePath(dbName)
        var total = 0L
        if (base.isFile) total += base.length()
        val wal = File("${base.absolutePath}-wal")
        if (wal.isFile) total += wal.length()
        return total
    }

    fun queryCountSafe(context: Context, dbName: String, sql: String): Int {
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
}
