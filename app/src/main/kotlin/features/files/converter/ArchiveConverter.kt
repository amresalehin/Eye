package com.amresalehin.emregallery.files.converter

import com.amresalehin.emregallery.files.explorer.FileExplorerToolsEngine
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import com.amresalehin.emregallery.files.disktree.*
import com.amresalehin.emregallery.files.duplicates.*

/**
 * Base64 encoding, GZIP compression, and ZIP/TAR/TAR.GZ/CBZ archive packing & repacking.
 */
internal object ArchiveFileConverter {

    // -------------------------------------------------------------------------
    // 6. Archives & Base64 Pipeline (ZIP / TAR / TAR.GZ / GZ / CBZ)
    // -------------------------------------------------------------------------

    internal fun convertToBase64(source: File, outDir: File, options: ConversionOptions): File {
        val out = FileConverterFormatRegistry.buildOutputFile(outDir, "${FileConverterFormatRegistry.baseNameWithoutExt(source)}_b64", "txt", options)
        val bytes = source.readBytes()
        val encoded = Base64.getEncoder().encodeToString(bytes)
        out.writeText(encoded, Charsets.UTF_8)
        return out
    }

    internal fun compressSingleGzip(source: File, outDir: File, options: ConversionOptions): File {
        val out = FileConverterFormatRegistry.buildOutputFile(outDir, source.name, "gz", options)
        BufferedInputStream(FileInputStream(source), 64 * 1024).use { inp ->
            GZIPOutputStream(BufferedOutputStream(FileOutputStream(out), 64 * 1024)).use { gzos ->
                inp.copyTo(gzos, 64 * 1024)
            }
        }
        return out
    }

    internal fun packSingleToArchive(source: File, outDir: File, options: ConversionOptions): File {
        val base = FileConverterFormatRegistry.baseNameWithoutExt(source)
        return when (options.targetFormat) {
            ConvertFormat.ZIP, ConvertFormat.CBZ -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, options.targetFormat.extension, options)
                writeZipArchive(listOf(source), out, options.zipCompressionLevel)
                out
            }
            ConvertFormat.TAR -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "tar", options)
                writeTarArchive(listOf(source), out, gzip = false)
                out
            }
            ConvertFormat.TAR_GZ -> {
                val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "tar.gz", options)
                writeTarArchive(listOf(source), out, gzip = true)
                out
            }
            else -> throw IllegalArgumentException("Unsupported archive format: ${options.targetFormat.label}")
        }
    }

    internal fun packFilesToArchive(files: List<File>, options: ConversionOptions): ConversionItemResult {
        val t0 = System.currentTimeMillis()
        val totalIn = files.sumOf { if (it.isFile) it.length() else 0L }
        return try {
            val outDir = FileConverterFormatRegistry.resolveOutputDirectory(files.first(), options)
            if (!outDir.exists()) outDir.mkdirs()
            val base = if (files.size == 1) FileConverterFormatRegistry.baseNameWithoutExt(files.first()) else "${FileConverterFormatRegistry.baseNameWithoutExt(files.first())}_bundle"
            val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, options.targetFormat.extension, options)
            when (options.targetFormat) {
                ConvertFormat.ZIP, ConvertFormat.CBZ -> writeZipArchive(files, out, options.zipCompressionLevel)
                ConvertFormat.TAR -> writeTarArchive(files, out, gzip = false)
                ConvertFormat.TAR_GZ -> writeTarArchive(files, out, gzip = true)
                else -> throw IllegalArgumentException("Unsupported bundle archive format: ${options.targetFormat.label}")
            }
            ConversionItemResult(
                sourcePath = "__batch__",
                sourceName = "${files.size} files packed",
                outputPaths = listOf(out.absolutePath),
                inputBytes = totalIn,
                outputBytes = out.length(),
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                success = true,
                message = out.name
            )
        } catch (t: Throwable) {
            ConversionItemResult(
                sourcePath = "__batch__",
                sourceName = "${files.size} files",
                outputPaths = emptyList(),
                inputBytes = totalIn,
                outputBytes = 0L,
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                success = false,
                message = t.message ?: "Archive packing failed"
            )
        }
    }

    internal fun repackArchive(source: File, srcExt: String, outDir: File, options: ConversionOptions): File {
        val base = FileConverterFormatRegistry.baseNameWithoutExt(source)
        val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, options.targetFormat.extension, options)
        val tempDir = File(outDir, ".repack_${System.nanoTime()}").apply { mkdirs() }
        try {
            // Extract source archive into tempDir
            if (srcExt == "zip" || srcExt == "cbz") {
                ZipFile(source).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val target = File(tempDir, entry.name)
                        if (!target.canonicalPath.startsWith(tempDir.canonicalPath)) continue
                        if (entry.isDirectory) {
                            target.mkdirs()
                        } else {
                            target.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { inp ->
                                BufferedOutputStream(FileOutputStream(target), 32 * 1024).use { inp.copyTo(it) }
                            }
                        }
                    }
                }
            } else {
                FileExplorerToolsEngine.extractTarOrGzip(source.absolutePath, tempDir.absolutePath)
            }
            val extractedChildren = tempDir.listFiles()?.toList().orEmpty()
            if (extractedChildren.isEmpty()) throw IllegalStateException("Archive is empty")
            when (options.targetFormat) {
                ConvertFormat.ZIP, ConvertFormat.CBZ -> writeZipArchive(extractedChildren, out, options.zipCompressionLevel)
                ConvertFormat.TAR -> writeTarArchive(extractedChildren, out, gzip = false)
                ConvertFormat.TAR_GZ -> writeTarArchive(extractedChildren, out, gzip = true)
                else -> throw IllegalArgumentException("Unsupported archive target: ${options.targetFormat.label}")
            }
            return out
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun writeZipArchive(files: List<File>, outFile: File, compressionLevel: Int) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile), 64 * 1024)).use { zos ->
            zos.setLevel(compressionLevel.coerceIn(0, 9))
            fun addRec(file: File, prefix: String) {
                val entryName = if (prefix.isEmpty()) file.name else "$prefix/${file.name}"
                if (file.isDirectory) {
                    val children = file.listFiles().orEmpty()
                    if (children.isEmpty()) {
                        zos.putNextEntry(ZipEntry("$entryName/"))
                        zos.closeEntry()
                    } else {
                        for (child in children) addRec(child, entryName)
                    }
                } else {
                    zos.putNextEntry(ZipEntry(entryName))
                    BufferedInputStream(FileInputStream(file), 64 * 1024).use { it.copyTo(zos, 64 * 1024) }
                    zos.closeEntry()
                }
            }
            for (f in files) addRec(f, "")
        }
    }

    private fun writeTarArchive(files: List<File>, outFile: File, gzip: Boolean) {
        val rawOut: OutputStream = BufferedOutputStream(FileOutputStream(outFile), 64 * 1024)
        val targetOut: OutputStream = if (gzip) GZIPOutputStream(rawOut) else rawOut
        targetOut.use { out ->
            fun addRec(file: File, prefix: String) {
                val entryName = if (prefix.isEmpty()) file.name else "$prefix/${file.name}"
                if (file.isDirectory) {
                    writeTarHeader(out, "$entryName/", 0L, isDir = true, mtimeSec = file.lastModified() / 1000L)
                    file.listFiles().orEmpty().forEach { addRec(it, entryName) }
                } else {
                    val size = file.length()
                    writeTarHeader(out, entryName, size, isDir = false, mtimeSec = file.lastModified() / 1000L)
                    BufferedInputStream(FileInputStream(file), 64 * 1024).use { it.copyTo(out, 64 * 1024) }
                    val pad = ((512L - (size % 512L)) % 512L).toInt()
                    if (pad > 0) out.write(ByteArray(pad))
                }
            }
            for (f in files) addRec(f, "")
            // Two 512-byte zero blocks mark EOF in POSIX TAR
            out.write(ByteArray(1024))
        }
    }

    private fun writeTarHeader(out: OutputStream, name: String, size: Long, isDir: Boolean, mtimeSec: Long) {
        val header = ByteArray(512)
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, min(nameBytes.size, 100))

        fun writeOctal(value: Long, offset: Int, length: Int) {
            val s = value.toString(8).padStart(length - 1, '0')
            val bytes = s.toByteArray(Charsets.US_ASCII)
            System.arraycopy(bytes, max(0, bytes.size - (length - 1)), header, offset, min(bytes.size, length - 1))
            header[offset + length - 1] = 0
        }

        writeOctal(if (isDir) 0x1EDL else 0x1A4L, 100, 8) // 0755 / 0644
        writeOctal(0L, 108, 8)
        writeOctal(0L, 116, 8)
        writeOctal(size, 124, 12)
        writeOctal(mtimeSec.coerceAtLeast(0L), 136, 12)
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        header[156] = if (isDir) '5'.code.toByte() else '0'.code.toByte()
        "ustar\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 257)
        "00".toByteArray(Charsets.US_ASCII).copyInto(header, 263)

        var checksum = 0L
        for (b in header) checksum += (b.toInt() and 0xFF)
        writeOctal(checksum, 148, 7)
        header[155] = ' '.code.toByte()
        out.write(header)
    }
}
