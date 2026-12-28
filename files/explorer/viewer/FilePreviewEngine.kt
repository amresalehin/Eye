package com.amresalehin.emregallery.files.explorer

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.roundToInt

@Immutable
data class HexChunk(
    val offset: Long,
    val totalBytes: Long,
    val lines: List<String>
)

@Immutable
data class AudioFileMetadata(
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val bitrateKbps: Int,
    val sampleRateHz: Int,
    val mimeType: String?
)

/**
 * Reusable PDF rendering session backed by Android's [PdfRenderer].
 * Callers must invoke [close] (or use `.use { ... }`) when finished to release native resources.
 */
class PdfDocumentSession private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) : Closeable {

    val pageCount: Int
        get() = renderer.pageCount

    fun renderPage(pageIndex: Int, targetWidthPx: Int = 1280): Bitmap? {
        if (pageIndex < 0 || pageIndex >= renderer.pageCount) return null
        val safeWidth = targetWidthPx.coerceAtLeast(1)
        return runCatching {
            renderer.openPage(pageIndex).use { page ->
                val pageWidth = page.width.coerceAtLeast(1)
                val pageHeight = page.height.coerceAtLeast(1)
                val targetHeight = ((pageHeight.toFloat() / pageWidth.toFloat()) * safeWidth)
                    .roundToInt()
                    .coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(safeWidth, targetHeight, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }.getOrNull()
    }

    override fun close() {
        runCatching { renderer.close() }
        runCatching { descriptor.close() }
    }

    companion object {
        fun open(path: String): Result<PdfDocumentSession> = runCatching {
            val file = File(path)
            if (!file.exists() || !file.isFile) {
                error("PDF file not found")
            }
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                val renderer = PdfRenderer(pfd)
                PdfDocumentSession(pfd, renderer)
            } catch (t: Throwable) {
                runCatching { pfd.close() }
                throw t
            }
        }
    }
}

/**
 * Universal file preview engine providing PDF rendering, hex dump chunking,
 * audio metadata extraction, JSON pretty-printing, and CSV table preview parsing.
 */
object UniversalFilePreviewEngine {

    private const val HEX_BYTES_PER_LINE = 16

    fun getPdfPageCount(path: String): Int {
        return PdfDocumentSession.open(path).getOrNull()?.use { it.pageCount } ?: 0
    }

    fun renderPdfPage(path: String, pageIndex: Int, targetWidthPx: Int = 1280): Bitmap? {
        return PdfDocumentSession.open(path).getOrNull()?.use { session ->
            session.renderPage(pageIndex, targetWidthPx)
        }
    }

    fun readHexChunk(
        path: String,
        offset: Long,
        length: Int = 4096
    ): Result<HexChunk> = runCatching {
        val file = File(path)
        if (!file.exists() || !file.isFile) {
            error("File not found")
        }
        val totalBytes = file.length()
        val safeOffset = offset.coerceIn(0L, totalBytes)
        val safeLength = length.coerceAtLeast(0)

        if (safeLength == 0 || safeOffset >= totalBytes) {
            return@runCatching HexChunk(
                offset = safeOffset,
                totalBytes = totalBytes,
                lines = emptyList()
            )
        }

        val toRead = minOf(safeLength.toLong(), totalBytes - safeOffset).toInt()
        val buffer = ByteArray(toRead)
        var actualRead = 0

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(safeOffset)
            while (actualRead < toRead) {
                val n = raf.read(buffer, actualRead, toRead - actualRead)
                if (n < 0) break
                actualRead += n
            }
        }

        val lines = ArrayList<String>((actualRead + HEX_BYTES_PER_LINE - 1) / HEX_BYTES_PER_LINE)
        var rowStart = 0
        while (rowStart < actualRead) {
            val rowEnd = minOf(rowStart + HEX_BYTES_PER_LINE, actualRead)
            val lineOffset = safeOffset + rowStart
            val sb = StringBuilder(80)
            sb.append(String.format(Locale.US, "%08X  ", lineOffset))

            for (i in 0 until HEX_BYTES_PER_LINE) {
                if (rowStart + i < rowEnd) {
                    val b = buffer[rowStart + i].toInt() and 0xFF
                    sb.append(String.format(Locale.US, "%02X", b))
                } else {
                    sb.append("  ")
                }
                if (i < HEX_BYTES_PER_LINE - 1) {
                    sb.append(' ')
                }
            }

            sb.append("  |")
            for (i in rowStart until rowEnd) {
                val b = buffer[i].toInt() and 0xFF
                sb.append(if (b in 0x20..0x7E) b.toChar() else '.')
            }
            sb.append('|')
            lines.add(sb.toString())
            rowStart += HEX_BYTES_PER_LINE
        }

        HexChunk(
            offset = safeOffset,
            totalBytes = totalBytes,
            lines = lines
        )
    }

    fun readAudioMetadata(path: String): AudioFileMetadata {
        val file = File(path)
        if (!file.exists() || !file.isFile) {
            return AudioFileMetadata(
                title = null,
                artist = null,
                album = null,
                durationMs = 0L,
                bitrateKbps = 0,
                sampleRateHz = 0,
                mimeType = null
            )
        }

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.takeIf { it.isNotBlank() }
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            val bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                ?.toIntOrNull()
                ?.coerceAtLeast(0)
                ?: 0
            val sampleRateHz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                    ?.toIntOrNull()
                    ?.coerceAtLeast(0)
                    ?: 0
            } else {
                0
            }
            val mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                ?.takeIf { it.isNotBlank() }

            AudioFileMetadata(
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                bitrateKbps = bitrateBps / 1000,
                sampleRateHz = sampleRateHz,
                mimeType = mimeType
            )
        } catch (_: Throwable) {
            AudioFileMetadata(
                title = null,
                artist = null,
                album = null,
                durationMs = 0L,
                bitrateKbps = 0,
                sampleRateHz = 0,
                mimeType = null
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun prettyFormatJson(raw: String): Result<String> = runCatching {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            error("JSON input is empty")
        }
        when (val parsed = JSONTokener(trimmed).nextValue()) {
            is JSONObject -> parsed.toString(2)
            is JSONArray -> parsed.toString(2)
            else -> error("Input is not a valid JSON object or array")
        }
    }

    fun parseCsvPreview(raw: String, maxRows: Int = Int.MAX_VALUE): List<List<String>> {
        if (raw.isEmpty() || maxRows <= 0) return emptyList()

        val rows = mutableListOf<List<String>>()
        var currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = raw.length

        while (i < len && rows.size < maxRows) {
            val ch = raw[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && raw[i + 1] == '"') {
                        field.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> {
                        if (field.isEmpty()) {
                            inQuotes = true
                        } else {
                            field.append(ch)
                        }
                    }
                    ',' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow)
                        currentRow = mutableListOf()
                        if (i + 1 < len && raw[i + 1] == '\n') {
                            i++
                        }
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow)
                        currentRow = mutableListOf()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }

        if (rows.size < maxRows && (field.isNotEmpty() || currentRow.isNotEmpty())) {
            currentRow.add(field.toString())
            rows.add(currentRow)
        }

        return rows
    }
}
