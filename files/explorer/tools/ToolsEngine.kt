package com.amresalehin.emregallery.files.explorer

import android.content.Context
import java.io.File

/**
 * Advanced file-management tools engine: archive inspection/extraction (ZIP, TAR, GZIP),
 * batch rename, multi-hash checksums, APK inspection/backup, encryption, and safe local Recycle Bin.
 *
 * Thin façade preserving 100% API compatibility while delegating each tool domain
 * to its dedicated single-responsibility module.
 */
object FileExplorerToolsEngine {

    const val ENCRYPTED_EXTENSION = FileCryptoHashTools.ENCRYPTED_EXTENSION

    fun invalidateToolScanCache() = InstalledAppTools.invalidateToolScanCache()

    // -------------------------------------------------------------------------
    // Archives (ZIP / TAR / GZIP)
    // -------------------------------------------------------------------------

    fun listZipEntries(zipPath: String): Result<List<ZipEntryInfo>> =
        FileArchiveTools.listZipEntries(zipPath)

    fun extractSingleZipEntry(
        zipPath: String,
        entryName: String,
        destDirPath: String
    ): FileOperationResult = FileArchiveTools.extractSingleZipEntry(zipPath, entryName, destDirPath)

    fun extractTarOrGzip(archivePath: String, destParentPath: String): FileOperationResult =
        FileArchiveTools.extractTarOrGzip(archivePath, destParentPath)

    // -------------------------------------------------------------------------
    // Batch Rename
    // -------------------------------------------------------------------------

    fun previewBatchRename(
        entries: List<FileEntry>,
        options: BatchRenameOptions
    ): List<BatchRenamePreviewItem> = FileBatchRenameTools.previewBatchRename(entries, options)

    fun executeBatchRename(previews: List<BatchRenamePreviewItem>): FileOperationResult =
        FileBatchRenameTools.executeBatchRename(previews)

    // -------------------------------------------------------------------------
    // Multi-Hash Checksums & AES-256-GCM Encryption
    // -------------------------------------------------------------------------

    fun computeAllHashes(file: File): MultiHashResult? =
        FileCryptoHashTools.computeAllHashes(file)

    fun encryptFileWithPassphrase(sourcePath: String, passphrase: String): FileOperationResult =
        FileCryptoHashTools.encryptFileWithPassphrase(sourcePath, passphrase)

    fun decryptFileWithPassphrase(sourcePath: String, passphrase: String): FileOperationResult =
        FileCryptoHashTools.decryptFileWithPassphrase(sourcePath, passphrase)

    // -------------------------------------------------------------------------
    // Safe Files Recycle Bin
    // -------------------------------------------------------------------------

    fun moveToTrash(context: Context, paths: List<String>): FileOperationResult =
        FileTrashManager.moveToTrash(context, paths)

    fun listTrash(context: Context): List<TrashedFileItem> =
        FileTrashManager.listTrash(context)

    fun restoreFromTrash(context: Context, itemIds: List<String>): FileOperationResult =
        FileTrashManager.restoreFromTrash(context, itemIds)

    fun deleteFromTrashPermanently(context: Context, itemIds: List<String>): FileOperationResult =
        FileTrashManager.deleteFromTrashPermanently(context, itemIds)

    fun emptyTrash(context: Context): FileOperationResult =
        FileTrashManager.emptyTrash(context)

    // -------------------------------------------------------------------------
    // Installed Apps & APK Inspection / Backup
    // -------------------------------------------------------------------------

    fun inspectApk(context: Context, apkPath: String): ApkInfo? =
        InstalledAppTools.inspectApk(context, apkPath)

    fun listInstalledApps(
        context: Context,
        includeSystemApps: Boolean = false,
        forceRefresh: Boolean = false
    ): List<InstalledAppItem> =
        InstalledAppTools.listInstalledApps(context, includeSystemApps, forceRefresh)

    fun backupInstalledAppApk(app: InstalledAppItem, destinationDirPath: String): FileOperationResult =
        InstalledAppTools.backupInstalledAppApk(app, destinationDirPath)
}
