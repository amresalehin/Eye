package com.amresalehin.emregallery.ai.agent

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.amresalehin.emregallery.files.explorer.FileContentSearchEngine
import com.amresalehin.emregallery.files.explorer.FileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import com.amresalehin.emregallery.ai.rag.*
import com.amresalehin.emregallery.notes.*

/**
 * Ad-hoc chat attachment parser that copies a picked [Uri] into `context.cacheDir`,
 * enforces a strict 15 MB size cap, extracts text via [FileContentSearchEngine]
 * (PDF, DOCX, XLSX, PPTX, ODT, EPUB, RTF, CSV, MD, TXT, JSON, XML, code), and falls
 * back to [PdfOcrExtractor] for scanned PDFs yielding < [PdfOcrExtractor.MIN_EMBEDDED_TEXT_CHARS] chars.
 *
 * Temporary files are always deleted in a `finally` block.
 */
object ChatAttachmentParser {

    const val MAX_ATTACHMENT_BYTES: Long = 15L * 1024L * 1024L
    const val DEFAULT_MAX_CHARS: Int = 12_000
    private const val COPY_BUFFER_SIZE = 16 * 1024

    suspend fun extractText(
        context: Context,
        uri: Uri,
        displayName: String,
        mimeType: String,
        maxChars: Int = DEFAULT_MAX_CHARS
    ): String? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val ext = resolveExtension(displayName, mimeType)
        val cacheFolder = File(appCtx.cacheDir, "chat_attachments").apply { mkdirs() }
        val tempFile = File(cacheFolder, "att_${UUID.randomUUID().toString().replace("-", "")}.$ext")

        try {
            val copied = appCtx.contentResolver.openInputStream(uri)?.use { input ->
                copyBounded(input, tempFile, MAX_ATTACHMENT_BYTES)
            } ?: return@withContext null

            if (copied <= 0L) return@withContext null

            extractTextFromLocalFile(
                context = appCtx,
                file = tempFile,
                displayName = displayName,
                extension = ext,
                mimeType = mimeType,
                maxChars = maxChars
            )
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    internal fun extractTextFromLocalFile(
        context: Context,
        file: File,
        displayName: String = file.name,
        extension: String = resolveExtension(displayName, ""),
        mimeType: String = "application/octet-stream",
        maxChars: Int = DEFAULT_MAX_CHARS,
        ocrFallback: (Context, File) -> String = { ctx, pdf ->
            PdfOcrExtractor.extractTextFromScannedPdf(ctx, pdf)
        }
    ): String? {
        if (!file.exists() || !file.isFile || file.length() <= 0L || file.length() > MAX_ATTACHMENT_BYTES) {
            return null
        }

        val entry = FileEntry(
            path = file.absolutePath,
            name = displayName.ifBlank { file.name },
            isDirectory = false,
            sizeBytes = file.length(),
            lastModifiedMillis = file.lastModified(),
            extension = extension.lowercase(Locale.ROOT),
            mimeType = mimeType.ifBlank { "application/octet-stream" }
        )

        var text = runCatching { FileContentSearchEngine.extractSearchableText(entry) }
            .getOrNull()
            .orEmpty()

        if (entry.extension == "pdf" && text.trim().length < PdfOcrExtractor.MIN_EMBEDDED_TEXT_CHARS) {
            val ocrText = runCatching { ocrFallback(context, file) }.getOrDefault("")
            if (ocrText.isNotBlank()) {
                text = if (text.isBlank()) ocrText else "$text\n\n$ocrText"
            }
        }

        return text
            .replace("\u0000", "")
            .trim()
            .take(maxChars.coerceAtLeast(1))
            .takeIf { it.isNotBlank() }
    }

    internal fun copyBounded(
        input: InputStream,
        destination: File,
        maxBytes: Long = MAX_ATTACHMENT_BYTES
    ): Long {
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        var total = 0L
        FileOutputStream(destination).use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    return -1L
                }
                out.write(buffer, 0, read)
            }
            out.flush()
        }
        return total
    }

    internal fun resolveExtension(displayName: String, mimeType: String): String {
        val fromName = TagSpacesSidecarCodec.extractFileExtension(displayName)
        if (fromName.isNotBlank()) return fromName

        val normalizedMime = mimeType.trim().lowercase(Locale.ROOT)
        val fromKnownMime = when (normalizedMime) {
            "application/pdf" -> "pdf"
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            "application/vnd.ms-word.document.macroenabled.12" -> "docm"
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
            "application/vnd.ms-excel.sheet.macroenabled.12" -> "xlsm"
            "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
            "application/vnd.ms-powerpoint.presentation.macroenabled.12" -> "pptm"
            "application/vnd.oasis.opendocument.text" -> "odt"
            "application/vnd.oasis.opendocument.spreadsheet" -> "ods"
            "application/vnd.oasis.opendocument.presentation" -> "odp"
            "application/epub+zip" -> "epub"
            "application/rtf", "text/rtf" -> "rtf"
            "text/csv" -> "csv"
            "text/markdown" -> "md"
            "application/json" -> "json"
            "application/xml", "text/xml" -> "xml"
            "text/html" -> "html"
            "text/plain" -> "txt"
            else -> null
        }
        if (fromKnownMime != null) return fromKnownMime

        return runCatching {
            MimeTypeMap.getSingleton()
                ?.getExtensionFromMimeType(normalizedMime)
                ?.lowercase(Locale.ROOT)
                ?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: "txt"
    }
}
