package com.amresalehin.emregallery.studio.backup

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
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
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Archive I/O, staging directory creation, streaming byte counters, and safe ZIP read/write helpers.
 */
internal object BackupArchiveIo {

    const val MANIFEST_ENTRY = "manifest.json"
    const val MEDIA_MANIFEST_ENTRY = "media_manifest.json"
    const val COLLECTIONS_ENTRY = "collections.json"
    const val CUSTOM_PLACES_ENTRY = "custom_places.json"
    const val DATABASES_PREFIX = "databases/"
    const val BUFFER_BYTES = 64 * 1024
    const val PROGRESS_EMIT_BYTES = 256L * 1024L
    const val MAX_TEXT_ENTRY_BYTES = 4 * 1024 * 1024

    fun validateManifest(manifest: BackupManifest) {
        if (manifest.formatVersion > BackupManifest.CURRENT_FORMAT_VERSION) {
            throw InvalidBackupArchiveException(
                "This backup requires a newer version of Emre (format v${manifest.formatVersion})."
            )
        }
        val supportedCategories = manifest.categories.mapNotNull { BackupCategory.fromId(it) }
        if (supportedCategories.isEmpty()) {
            throw InvalidBackupArchiveException("This backup contains no supported categories to restore.")
        }
    }

    fun createStagingDir(context: Context, prefix: String): File {
        val root = File(context.cacheDir, "emre_backup_staging").apply { mkdirs() }
        return File(root, "${prefix}_${UUID.randomUUID()}").apply { mkdirs() }
    }

    fun isZipArchive(file: File): Boolean {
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

    fun writeBytesZipEntry(zipOut: ZipOutputStream, name: String, bytes: ByteArray) {
        zipOut.putNextEntry(ZipEntry(name))
        zipOut.write(bytes)
        zipOut.closeEntry()
    }

    fun writeFileZipEntry(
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

    fun writeOutputArchive(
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

    fun copyInputToTempFile(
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

    fun readZipTextEntry(zipFile: File, entryName: String): String? {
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
            throw InvalidBackupArchiveException("File is not a valid Emre backup archive.", err)
        }
    }

    fun extractZipSafely(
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
