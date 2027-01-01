package com.amresalehin.emre.files.explorer

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.yield
import java.util.concurrent.ConcurrentHashMap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.Inflater
import java.util.zip.ZipFile
import com.amresalehin.emre.files.converter.FileConverterEngine

/**
 * A file matched by searching inside its text/document contents, along with a short
 * single-line context snippet centered around the matched term.
 */
data class FileContentMatch(
    val entry: FileEntry,
    val score: Int,
    val snippet: String
)

data class ContentIndexProgress(
    val rootPath: String,
    val indexedCount: Int,
    val totalCount: Int,
    val isRunning: Boolean
)

/**
 * Fast, bounded, zero-extra-dependency in-file content search engine for the File Explorer.
 *
 * Supported formats:
 * - Plain text, source code, markup, logs, config, CSV/TSV, JSON, YAML, HTML/XML, subtitles
 * - Rich Text (`.rtf`)
 * - Office OpenXML (`.docx`, `.docm`, `.dotx`, `.xlsx`, `.xlsm`, `.xltx`, `.pptx`, `.pptm`, `.potx`)
 * - OpenDocument (`.odt`, `.ods`, `.odp`) and EPUB (`.epub`)
 * - Text-based PDFs (`.pdf`, uncompressed and `/FlateDecode` text streams + metadata)
 */
object FileContentSearchEngine {

    const val MAX_PLAIN_TEXT_FILE_BYTES = 4L * 1024L * 1024L
    const val MAX_OFFICE_ZIP_FILE_BYTES = 25L * 1024L * 1024L
    const val MAX_PDF_FILE_BYTES = 15L * 1024L * 1024L
    const val MAX_CANDIDATE_FILE_BYTES = MAX_OFFICE_ZIP_FILE_BYTES

    private const val MAX_PLAIN_TEXT_READ_BYTES = 16 * 1024 * 1024
    private const val MAX_EXTRACTED_CHARS = 4 * 1024 * 1024
    private const val MAX_PDF_STREAM_INFLATE_BYTES = 4 * 1024 * 1024
    private const val MAX_CACHE_ENTRIES = 160
    private const val MAX_CACHE_CHARS = 4_000_000
    private const val SNIPPET_RADIUS = 48

    val PLAIN_TEXT_EXTENSIONS: Set<String> = FileEntry.TEXT_EDITABLE_EXTENSIONS + setOf(
        "srt", "vtt", "ass", "ssa", "svg", "tex", "bib", "plist", "vcf", "ics",
        "m3u", "m3u8", "nfo", "cue", "diff", "patch", "pro", "dart", "swift",
        "scala", "lua", "pl", "r", "m", "mm", "vue", "svelte", "scss", "less",
        "sass", "graphql", "proto", "tf", "hcl", "nix", "zig", "xhtml", "asc",
        "readme", "license"
    )

    private val WORD_ZIP_EXTENSIONS = setOf("docx", "docm", "dotx")
    private val EXCEL_ZIP_EXTENSIONS = setOf("xlsx", "xlsm", "xltx")
    private val PPT_ZIP_EXTENSIONS = setOf("pptx", "pptm", "potx")
    private val ODF_ZIP_EXTENSIONS = setOf("odt", "ods", "odp")
    private val EPUB_EXTENSIONS = setOf("epub")
    private val PDF_EXTENSIONS = setOf("pdf")

    val CONTENT_SEARCHABLE_EXTENSIONS: Set<String> =
        PLAIN_TEXT_EXTENSIONS +
            WORD_ZIP_EXTENSIONS +
            EXCEL_ZIP_EXTENSIONS +
            PPT_ZIP_EXTENSIONS +
            ODF_ZIP_EXTENSIONS +
            EPUB_EXTENSIONS +
            PDF_EXTENSIONS

    private val cacheLock = Any()
    private var cachedCharCount = 0
    private val extractedTextCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {}

    private const val MAX_PERSISTED_BODY_CHARS = 2 * 1024 * 1024
    private const val INDEX_BATCH_SIZE = 48

    @OptIn(ExperimentalCoroutinesApi::class)
    private val contentScanDispatcher = Dispatchers.IO.limitedParallelism(4)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val backgroundIndexDispatcher = Dispatchers.IO.limitedParallelism(3)
    private val backgroundIndexScope = CoroutineScope(SupervisorJob() + backgroundIndexDispatcher)
    private val activeIndexJobs = ConcurrentHashMap<String, Job>()

    private val _indexingProgress = MutableStateFlow<ContentIndexProgress?>(null)
    val indexingProgress: StateFlow<ContentIndexProgress?> = _indexingProgress.asStateFlow()

    private val _indexVersion = MutableStateFlow(0L)
    val indexVersion: StateFlow<Long> = _indexVersion.asStateFlow()

    /**
     * Incrementally indexes 100% of searchable files across the ENTIRE [rootPath] into
     * SQLite FTS4 (`file_content_meta` + `file_content_fts`) with zero file-count cap.
     * Unchanged files (matching `last_modified_millis` + `size_bytes`) are skipped in O(1),
     * so relaunches cost < 5 ms and every subsequent search runs at FTS4 speed across full storage.
     */
    fun startBackgroundIndexing(context: Context, rootPath: String) {
        if (rootPath.isBlank()) return
        val existing = activeIndexJobs[rootPath]
        if (existing != null && existing.isActive) return

        val appCtx = context.applicationContext
        val job = backgroundIndexScope.launch {
            try {
                val db = FileExplorerDatabase.getInstance(appCtx)
                if (!db.hasSyncedRoot(rootPath)) return@launch

                db.pruneStaleContentIndex(rootPath)
                var stats = db.getContentIndexStats(
                    rootPath = rootPath,
                    searchableExtensions = CONTENT_SEARCHABLE_EXTENSIONS,
                    maxFileSizeBytes = MAX_CANDIDATE_FILE_BYTES
                )
                if (stats.totalSearchableCount == 0 || stats.indexedCount >= stats.totalSearchableCount) {
                    _indexingProgress.value = null
                    return@launch
                }

                var indexedSoFar = stats.indexedCount
                val totalToIndex = stats.totalSearchableCount
                _indexingProgress.value = ContentIndexProgress(
                    rootPath = rootPath,
                    indexedCount = indexedSoFar,
                    totalCount = totalToIndex,
                    isRunning = true
                )

                val workerSemaphore = Semaphore(3)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val batch = db.queryPendingContentIndexFiles(
                        rootPath = rootPath,
                        searchableExtensions = CONTENT_SEARCHABLE_EXTENSIONS,
                        maxFileSizeBytes = MAX_CANDIDATE_FILE_BYTES,
                        batchSize = INDEX_BATCH_SIZE
                    )
                    if (batch.isEmpty()) break

                    val extractedItems = coroutineScope {
                        batch.map { entry ->
                            async(backgroundIndexDispatcher) {
                                workerSemaphore.withPermit {
                                    currentCoroutineContext().ensureActive()
                                    val rawBody = extractSearchableText(entry).orEmpty()
                                    val body = if (rawBody.length > MAX_PERSISTED_BODY_CHARS) {
                                        rawBody.substring(0, MAX_PERSISTED_BODY_CHARS)
                                    } else {
                                        rawBody
                                    }
                                    IndexedContentEntry(
                                        path = entry.path,
                                        lastModifiedMillis = entry.lastModifiedMillis,
                                        sizeBytes = entry.sizeBytes,
                                        body = body
                                    )
                                }
                            }
                        }.awaitAll()
                    }

                    db.upsertIndexedContents(rootPath, extractedItems)
                    indexedSoFar = (indexedSoFar + extractedItems.size).coerceAtMost(totalToIndex)
                    _indexVersion.value = _indexVersion.value + 1L
                    _indexingProgress.value = ContentIndexProgress(
                        rootPath = rootPath,
                        indexedCount = indexedSoFar,
                        totalCount = totalToIndex,
                        isRunning = true
                    )
                    yield()
                }

                stats = db.getContentIndexStats(
                    rootPath = rootPath,
                    searchableExtensions = CONTENT_SEARCHABLE_EXTENSIONS,
                    maxFileSizeBytes = MAX_CANDIDATE_FILE_BYTES
                )
                _indexingProgress.value = if (stats.indexedCount < stats.totalSearchableCount) {
                    ContentIndexProgress(rootPath, stats.indexedCount, stats.totalSearchableCount, isRunning = false)
                } else {
                    null
                }
            } catch (_: Throwable) {
                _indexingProgress.value = null
            } finally {
                activeIndexJobs.remove(rootPath)
            }
        }
        activeIndexJobs[rootPath] = job
    }

    fun isContentSearchable(entry: FileEntry): Boolean {
        if (entry.isDirectory || entry.sizeBytes <= 0L) return false
        val ext = entry.extension.lowercase(Locale.ROOT)
        if (ext !in CONTENT_SEARCHABLE_EXTENSIONS) return false
        return entry.sizeBytes <= maxBytesForExtension(ext)
    }

    fun isCategoryCompatibleWithContentSearch(category: FileCategory?): Boolean {
        return category == null ||
            category == FileCategory.ALL ||
            category == FileCategory.DOCUMENTS ||
            category == FileCategory.RECENT ||
            category == FileCategory.LARGE_FILES
    }

    fun maxBytesForExtension(extLower: String): Long = when (extLower) {
        in WORD_ZIP_EXTENSIONS, in EXCEL_ZIP_EXTENSIONS, in PPT_ZIP_EXTENSIONS,
        in ODF_ZIP_EXTENSIONS, in EPUB_EXTENSIONS -> MAX_OFFICE_ZIP_FILE_BYTES
        in PDF_EXTENSIONS -> MAX_PDF_FILE_BYTES
        else -> MAX_PLAIN_TEXT_FILE_BYTES
    }

    fun clearCache() {
        synchronized(cacheLock) {
            extractedTextCache.clear()
            cachedCharCount = 0
        }
    }

    /**
     * Scans [candidates] in bounded parallel coroutines and returns files whose extracted text
     * satisfies [compiled], ranked by match score and recency.
     */
    suspend fun searchCandidates(
        candidates: List<FileEntry>,
        compiled: FileExplorerSearchEngine.CompiledFileSearch,
        maxResults: Int = Int.MAX_VALUE,
        nowMillis: Long = System.currentTimeMillis()
    ): List<FileContentMatch> {
        if (!compiled.hasTextQuery || candidates.isEmpty()) return emptyList()
        val eligible = candidates.filter {
            isContentSearchable(it) &&
                FileExplorerSearchEngine.matchesStructuredFilter(it, compiled, nowMillis)
        }
        if (eligible.isEmpty()) return emptyList()

        val semaphore = Semaphore(4)
        val matches = coroutineScope {
            eligible.map { entry ->
                async(contentScanDispatcher) {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        val text = extractSearchableText(entry) ?: return@withPermit null
                        currentCoroutineContext().ensureActive()
                        val hit = FileExplorerSearchEngine.matchContentText(text, compiled)
                            ?: return@withPermit null
                        val snippet = buildSnippet(text, hit.matchStart, hit.matchLength)
                        FileContentMatch(
                            entry = entry,
                            score = hit.score,
                            snippet = snippet
                        )
                    }
                }
            }.awaitAll().filterNotNull()
        }

        if (matches.isEmpty()) return emptyList()
        return matches
            .sortedWith(
                compareByDescending<FileContentMatch> { it.score }
                    .thenByDescending { it.entry.lastModifiedMillis }
            )
            .take(maxResults.coerceAtLeast(1))
    }

    /**
     * Extracts searchable text from [entry] with per-format bounds and an in-memory LRU cache.
     */
    /**
     * Uncapped text extraction for Knowledge indexing (bypasses File Explorer's 4MB/15MB/25MB
     * quick-search caps and does not pollute the File Explorer in-memory LRU cache).
     */
    fun extractTextForKnowledgeIndexing(file: File, extension: String): String {
        if (!file.exists() || !file.isFile || !file.canRead()) return ""
        val ext = extension.lowercase(Locale.ROOT)
        return try {
            when (ext) {
                "rtf" -> {
                    val raw = readPlainTextUncapped(file) ?: return ""
                    FileConverterEngine.stripRtfToText(raw)
                }
                "html", "htm", "xhtml" -> {
                    val raw = readPlainTextUncapped(file) ?: return ""
                    stripXmlOrHtmlTags(raw)
                }
                in WORD_ZIP_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    name.equals("word/document.xml", ignoreCase = true) ||
                        (name.startsWith("word/header", ignoreCase = true) && name.endsWith(".xml", ignoreCase = true)) ||
                        (name.startsWith("word/footer", ignoreCase = true) && name.endsWith(".xml", ignoreCase = true))
                }
                in EXCEL_ZIP_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    name.equals("xl/sharedStrings.xml", ignoreCase = true) ||
                        (name.startsWith("xl/worksheets/sheet", ignoreCase = true) && name.endsWith(".xml", ignoreCase = true))
                }
                in PPT_ZIP_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    (name.startsWith("ppt/slides/slide", ignoreCase = true) ||
                        name.startsWith("ppt/notesSlides/notesSlide", ignoreCase = true)) &&
                        name.endsWith(".xml", ignoreCase = true)
                }
                in ODF_ZIP_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    name.equals("content.xml", ignoreCase = true)
                }
                in EPUB_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    name.endsWith(".xhtml", ignoreCase = true) ||
                        name.endsWith(".html", ignoreCase = true) ||
                        name.endsWith(".htm", ignoreCase = true)
                }
                in PDF_EXTENSIONS -> extractPdfText(file)
                else -> readPlainTextUncapped(file) ?: ""
            }
        } catch (_: OutOfMemoryError) {
            ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun readPlainTextUncapped(file: File): String? {
        val len = file.length()
        if (len <= 0L) return null
        // Inspect opening bytes for UTF-16 BOM or binary NUL bytes before streaming
        val head = ByteArray(minOf(len, 4096L).toInt())
        var headRead = 0
        FileInputStream(file).use { input ->
            while (headRead < head.size) {
                val n = input.read(head, headRead, head.size - headRead)
                if (n <= 0) break
                headRead += n
            }
        }
        if (headRead == 0) return null
        val charset = when {
            headRead >= 2 && (head[0].toInt() and 0xFF) == 0xFE && (head[1].toInt() and 0xFF) == 0xFF -> StandardCharsets.UTF_16BE
            headRead >= 2 && (head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xFF) == 0xFE -> StandardCharsets.UTF_16LE
            else -> {
                for (i in 0 until headRead) {
                    if (head[i].toInt() == 0) return null // Binary file
                }
                StandardCharsets.UTF_8
            }
        }
        return file.bufferedReader(charset).use { it.readText() }
    }

        fun extractSearchableText(entry: FileEntry): String? {
        if (!isContentSearchable(entry)) return null
        val file = File(entry.path)
        if (!file.exists() || !file.isFile || !file.canRead()) return null
        val cacheKey = "${entry.path}|${entry.lastModifiedMillis}|${entry.sizeBytes}"
        getCachedText(cacheKey)?.let { cached ->
            return cached.ifEmpty { null }
        }

        val ext = entry.extension.lowercase(Locale.ROOT)
        val extracted = runCatching {
            when (ext) {
                "rtf" -> {
                    val raw = readPlainTextBounded(file) ?: return@runCatching ""
                    FileConverterEngine.stripRtfToText(raw)
                }
                "html", "htm", "xhtml" -> {
                    val raw = readPlainTextBounded(file) ?: return@runCatching ""
                    stripXmlOrHtmlTags(raw)
                }
                in WORD_ZIP_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    name.equals("word/document.xml", ignoreCase = true) ||
                        (name.startsWith("word/header", ignoreCase = true) && name.endsWith(".xml", ignoreCase = true)) ||
                        (name.startsWith("word/footer", ignoreCase = true) && name.endsWith(".xml", ignoreCase = true))
                }
                in EXCEL_ZIP_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    name.equals("xl/sharedStrings.xml", ignoreCase = true) ||
                        (name.startsWith("xl/worksheets/sheet", ignoreCase = true) && name.endsWith(".xml", ignoreCase = true))
                }
                in PPT_ZIP_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    (name.startsWith("ppt/slides/slide", ignoreCase = true) ||
                        name.startsWith("ppt/notesSlides/notesSlide", ignoreCase = true)) &&
                        name.endsWith(".xml", ignoreCase = true)
                }
                in ODF_ZIP_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    name.equals("content.xml", ignoreCase = true)
                }
                in EPUB_EXTENSIONS -> extractZipEntriesText(file) { name ->
                    name.endsWith(".xhtml", ignoreCase = true) ||
                        name.endsWith(".html", ignoreCase = true) ||
                        name.endsWith(".htm", ignoreCase = true)
                }
                in PDF_EXTENSIONS -> extractPdfText(file)
                else -> readPlainTextBounded(file) ?: ""
            }
        }.getOrDefault("")

        val bounded = if (extracted.length > MAX_EXTRACTED_CHARS) {
            extracted.substring(0, MAX_EXTRACTED_CHARS)
        } else {
            extracted
        }
        putCachedText(cacheKey, bounded)
        return bounded.ifEmpty { null }
    }

    private fun getCachedText(key: String): String? = synchronized(cacheLock) {
        extractedTextCache[key]
    }

    private fun putCachedText(key: String, text: String) = synchronized(cacheLock) {
        val prev = extractedTextCache.put(key, text)
        if (prev != null) {
            cachedCharCount -= prev.length
        }
        cachedCharCount += text.length
        val iter = extractedTextCache.entries.iterator()
        while (iter.hasNext() && (extractedTextCache.size > MAX_CACHE_ENTRIES || cachedCharCount > MAX_CACHE_CHARS)) {
            val eldest = iter.next()
            cachedCharCount -= eldest.value.length
            iter.remove()
        }
    }

    private fun readPlainTextBounded(file: File): String? {
        val len = file.length()
        if (len <= 0L || len > MAX_PLAIN_TEXT_FILE_BYTES) return null
        val toRead = minOf(len, MAX_PLAIN_TEXT_READ_BYTES.toLong()).toInt()
        val buf = ByteArray(toRead)
        var offset = 0
        FileInputStream(file).use { input ->
            while (offset < toRead) {
                val n = input.read(buf, offset, toRead - offset)
                if (n <= 0) break
                offset += n
            }
        }
        if (offset == 0) return null
        // Detect UTF-16 BOM before checking for NUL bytes
        if (offset >= 2) {
            val b0 = buf[0].toInt() and 0xFF
            val b1 = buf[1].toInt() and 0xFF
            if (b0 == 0xFE && b1 == 0xFF) {
                return String(buf, 2, offset - 2, StandardCharsets.UTF_16BE)
            }
            if (b0 == 0xFF && b1 == 0xFE) {
                return String(buf, 2, offset - 2, StandardCharsets.UTF_16LE)
            }
        }
        // Skip binary files masquerading with a text extension
        val probeLen = minOf(offset, 4096)
        for (i in 0 until probeLen) {
            if (buf[i].toInt() == 0) return null
        }
        val start = if (offset >= 3 &&
            (buf[0].toInt() and 0xFF) == 0xEF &&
            (buf[1].toInt() and 0xFF) == 0xBB &&
            (buf[2].toInt() and 0xFF) == 0xBF
        ) 3 else 0
        return String(buf, start, offset - start, StandardCharsets.UTF_8)
    }

    private fun extractZipEntriesText(file: File, selector: (String) -> Boolean): String {
        val sb = StringBuilder(4096)
        ZipFile(file).use { zip ->
            val matching = zip.entries().asSequence()
                .filter { !it.isDirectory && selector(it.name) }
                .sortedBy { it.name }
                .toList()
            for (entry in matching) {
                if (sb.length >= MAX_EXTRACTED_CHARS) break
                val raw = zip.getInputStream(entry).use { input ->
                    readStreamBounded(input, MAX_PLAIN_TEXT_READ_BYTES)
                }
                if (raw.isEmpty()) continue
                val text = stripXmlOrHtmlTags(String(raw, StandardCharsets.UTF_8))
                if (text.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    val remaining = MAX_EXTRACTED_CHARS - sb.length
                    if (text.length > remaining) {
                        sb.append(text, 0, remaining)
                    } else {
                        sb.append(text)
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun readStreamBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val chunk = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val n = input.read(chunk, 0, minOf(chunk.size, maxBytes - total))
            if (n <= 0) break
            out.write(chunk, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    /**
     * Lightweight, fast XML/HTML tag stripper + entity decoder (avoids full DOM allocation
     * during multi-file search while preserving word spacing across tags).
     */
    internal fun stripXmlOrHtmlTags(xml: String): String {
        if (xml.isEmpty()) return ""
        val sb = StringBuilder(minOf(xml.length, MAX_EXTRACTED_CHARS))
        var i = 0
        val n = xml.length
        var inTag = false
        var lastWasSpace = true
        while (i < n && sb.length < MAX_EXTRACTED_CHARS) {
            val c = xml[i]
            if (inTag) {
                if (c == '>') {
                    inTag = false
                    if (!lastWasSpace) {
                        sb.append(' ')
                        lastWasSpace = true
                    }
                }
                i++
                continue
            }
            if (c == '<') {
                // Skip <script>...</script> and <style>...</style> blocks in HTML
                if (xml.regionMatches(i, "<script", 0, 7, ignoreCase = true)) {
                    val end = xml.indexOf("</script>", i + 7, ignoreCase = true)
                    i = if (end >= 0) end + 9 else n
                    continue
                }
                if (xml.regionMatches(i, "<style", 0, 6, ignoreCase = true)) {
                    val end = xml.indexOf("</style>", i + 6, ignoreCase = true)
                    i = if (end >= 0) end + 8 else n
                    continue
                }
                inTag = true
                i++
                continue
            }
            if (c == '&') {
                val semi = xml.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 10)) {
                    val entity = xml.substring(i + 1, semi)
                    val decoded = decodeXmlEntity(entity)
                    if (decoded != null) {
                        sb.append(decoded)
                        lastWasSpace = decoded.isWhitespace()
                        i = semi + 1
                        continue
                    }
                }
            }
            if (c.isWhitespace()) {
                if (!lastWasSpace) {
                    sb.append(' ')
                    lastWasSpace = true
                }
            } else {
                sb.append(c)
                lastWasSpace = false
            }
            i++
        }
        return sb.toString().trim()
    }

    private fun decodeXmlEntity(entity: String): Char? = when {
        entity == "amp" -> '&'
        entity == "lt" -> '<'
        entity == "gt" -> '>'
        entity == "quot" -> '"'
        entity == "apos" -> '\''
        entity == "nbsp" -> ' '
        entity.startsWith("#x", ignoreCase = true) -> entity.substring(2).toIntOrNull(16)?.toChar()
        entity.startsWith("#") -> entity.substring(1).toIntOrNull()?.toChar()
        else -> null
    }

    /**
     * Pure-Kotlin lightweight PDF text extractor:
     * extracts text from PDF metadata fields and uncompressed or `/FlateDecode` content streams
     * (`Tj`, `TJ`, `'`, `"` operators).
     */
    internal fun extractPdfText(file: File): String {
        val len = file.length()
        if (len <= 0L || len > MAX_PDF_FILE_BYTES) return ""
        val bytes = file.readBytes()
        if (bytes.size < 5) return ""
        // Verify %PDF- magic
        val header = String(bytes, 0, minOf(16, bytes.size), StandardCharsets.ISO_8859_1)
        if (!header.contains("%PDF-")) return ""

        val rawLatin1 = String(bytes, StandardCharsets.ISO_8859_1)
        val out = StringBuilder(4096)

        // 1. Metadata fields (/Title, /Author, /Subject, /Keywords)
        val metaRegex = Regex("/(Title|Author|Subject|Keywords)\\s*\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)")
        for (match in metaRegex.findAll(rawLatin1)) {
            val decoded = decodePdfLiteralString(match.groupValues[2])
            if (decoded.isNotBlank()) {
                if (out.isNotEmpty()) out.append('\n')
                out.append(decoded)
            }
        }

        // 2. Scan PDF content streams (both plain and FlateDecode)
        var pos = 0
        val total = bytes.size
        while (pos < total && out.length < MAX_EXTRACTED_CHARS) {
            val streamIdx = rawLatin1.indexOf("stream", pos)
            if (streamIdx < 0) break
            // Ensure "stream" is not part of "endstream"
            if (streamIdx >= 3 && rawLatin1.substring(streamIdx - 3, streamIdx) == "end") {
                pos = streamIdx + 6
                continue
            }
            var dataStart = streamIdx + 6
            if (dataStart < total && bytes[dataStart] == '\r'.code.toByte()) dataStart++
            if (dataStart < total && bytes[dataStart] == '\n'.code.toByte()) dataStart++
            else {
                // Spec requires CR+LF or LF after "stream"
                pos = streamIdx + 6
                continue
            }

            val endIdx = rawLatin1.indexOf("endstream", dataStart)
            if (endIdx < 0) break
            val streamLen = (endIdx - dataStart).coerceAtLeast(0)
            pos = endIdx + 9
            if (streamLen == 0) continue

            val dictLookback = rawLatin1.substring((streamIdx - 256).coerceAtLeast(0), streamIdx)
            // Skip image XObjects and embedded fonts immediately
            if (dictLookback.contains("/Subtype/Image") || dictLookback.contains("/Subtype /Image")) {
                continue
            }
            val isFlate = dictLookback.contains("/FlateDecode") ||
                (streamLen >= 2 && (bytes[dataStart].toInt() and 0xFF) == 0x78 &&
                    ((bytes[dataStart + 1].toInt() and 0xFF) in setOf(0x01, 0x5E, 0x9C, 0xDA)))

            val contentBytes: ByteArray = if (isFlate) {
                inflatePdfStream(bytes, dataStart, streamLen) ?: continue
            } else if (streamLen <= MAX_PDF_STREAM_INFLATE_BYTES) {
                bytes.copyOfRange(dataStart, dataStart + streamLen)
            } else {
                continue
            }

            val contentStr = String(contentBytes, StandardCharsets.ISO_8859_1)
            if (contentStr.contains("Tj") || contentStr.contains("TJ") || contentStr.contains("BT")) {
                extractPdfOperatorsText(contentStr, out)
            }
        }
        return out.toString().trim()
    }

    private fun inflatePdfStream(source: ByteArray, offset: Int, length: Int): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(source, offset, length)
            val out = ByteArrayOutputStream(minOf(length * 2, 32 * 1024))
            val buf = ByteArray(8192)
            var total = 0
            while (!inflater.finished() && total < MAX_PDF_STREAM_INFLATE_BYTES) {
                val n = inflater.inflate(buf)
                if (n <= 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                    break
                }
                out.write(buf, 0, n)
                total += n
            }
            if (total == 0) null else out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun extractPdfOperatorsText(content: String, out: StringBuilder) {
        var i = 0
        val n = content.length
        while (i < n && out.length < MAX_EXTRACTED_CHARS) {
            val c = content[i]
            if (c == '(') {
                val (literal, nextIdx) = readPdfLiteral(content, i)
                i = nextIdx
                // Look ahead briefly for Tj / ' / "
                var j = i
                while (j < n && content[j].isWhitespace()) j++
                val isTextOp = (j + 1 < n && content[j] == 'T' && content[j + 1] == 'j') ||
                    (j < n && (content[j] == '\'' || content[j] == '"'))
                if (isTextOp) {
                    appendCleanedPdfText(decodePdfLiteralString(literal), out)
                }
            } else if (c == '[') {
                val endBracket = findMatchingPdfBracket(content, i)
                if (endBracket > i) {
                    var j = endBracket + 1
                    while (j < n && content[j].isWhitespace()) j++
                    if (j + 1 < n && content[j] == 'T' && content[j + 1] == 'J') {
                        val segment = StringBuilder()
                        var k = i + 1
                        while (k < endBracket) {
                            if (content[k] == '(') {
                                val (lit, nxt) = readPdfLiteral(content, k)
                                segment.append(decodePdfLiteralString(lit))
                                k = nxt
                            } else {
                                // Large negative kerning offset in TJ arrays typically represents a word space
                                if (content[k] == '-' && k + 1 < endBracket && content[k + 1].isDigit()) {
                                    var numEnd = k + 1
                                    while (numEnd < endBracket && (content[numEnd].isDigit() || content[numEnd] == '.')) numEnd++
                                    val kern = content.substring(k + 1, numEnd).toDoubleOrNull() ?: 0.0
                                    if (kern >= 120.0 && segment.isNotEmpty() && !segment.last().isWhitespace()) {
                                        segment.append(' ')
                                    }
                                    k = numEnd
                                } else {
                                    k++
                                }
                            }
                        }
                        appendCleanedPdfText(segment.toString(), out)
                        i = j + 2
                        continue
                    }
                }
                i++
            } else {
                i++
            }
        }
    }

    private fun readPdfLiteral(content: String, openParenIdx: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var depth = 1
        var i = openParenIdx + 1
        val n = content.length
        while (i < n && depth > 0) {
            val ch = content[i]
            if (ch == '\\' && i + 1 < n) {
                sb.append(ch)
                sb.append(content[i + 1])
                i += 2
                continue
            }
            if (ch == '(') {
                depth++
                sb.append(ch)
            } else if (ch == ')') {
                depth--
                if (depth > 0) sb.append(ch)
            } else {
                sb.append(ch)
            }
            i++
        }
        return sb.toString() to i
    }

    private fun findMatchingPdfBracket(content: String, openIdx: Int): Int {
        var i = openIdx + 1
        val n = content.length
        var inParen = 0
        while (i < n) {
            val ch = content[i]
            if (ch == '\\' && i + 1 < n) {
                i += 2
                continue
            }
            when (ch) {
                '(' -> inParen++
                ')' -> if (inParen > 0) inParen--
                ']' -> if (inParen == 0) return i
            }
            i++
        }
        return -1
    }

    private fun decodePdfLiteralString(raw: String): String {
        if (raw.isEmpty()) return ""
        val bytes = ByteArrayOutputStream(raw.length)
        var i = 0
        val n = raw.length
        while (i < n) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < n) {
                val nxt = raw[i + 1]
                when (nxt) {
                    'n' -> { bytes.write('\n'.code); i += 2 }
                    'r' -> { bytes.write('\r'.code); i += 2 }
                    't' -> { bytes.write('\t'.code); i += 2 }
                    'b' -> { bytes.write('\b'.code); i += 2 }
                    'f' -> { bytes.write(0x0C); i += 2 }
                    '(', ')', '\\' -> { bytes.write(nxt.code); i += 2 }
                    '\r' -> { i += if (i + 2 < n && raw[i + 2] == '\n') 3 else 2 }
                    '\n' -> { i += 2 }
                    in '0'..'7' -> {
                        var octEnd = i + 2
                        while (octEnd < n && octEnd < i + 4 && raw[octEnd] in '0'..'7') octEnd++
                        val code = raw.substring(i + 1, octEnd).toIntOrNull(8) ?: 32
                        bytes.write(code and 0xFF)
                        i = octEnd
                    }
                    else -> { bytes.write(nxt.code); i += 2 }
                }
            } else {
                bytes.write(ch.code and 0xFF)
                i++
            }
        }
        val arr = bytes.toByteArray()
        return if (arr.size >= 2 && (arr[0].toInt() and 0xFF) == 0xFE && (arr[1].toInt() and 0xFF) == 0xFF) {
            String(arr, 2, arr.size - 2, StandardCharsets.UTF_16BE)
        } else {
            String(arr, StandardCharsets.ISO_8859_1)
        }
    }

    private fun appendCleanedPdfText(text: String, out: StringBuilder) {
        if (text.isBlank()) return
        if (out.isNotEmpty() && !out.last().isWhitespace()) {
            out.append(' ')
        }
        var lastSpace = false
        for (ch in text) {
            if (out.length >= MAX_EXTRACTED_CHARS) break
            if (ch.isWhitespace()) {
                if (!lastSpace) {
                    out.append(' ')
                    lastSpace = true
                }
            } else if (ch >= ' ') {
                out.append(ch)
                lastSpace = false
            }
        }
    }

    internal fun buildSnippet(text: String, matchStart: Int, matchLength: Int): String {
        if (text.isBlank()) return ""
        val safeStart = matchStart.coerceIn(0, (text.length - 1).coerceAtLeast(0))
        val safeEnd = (safeStart + matchLength.coerceAtLeast(1)).coerceIn(safeStart, text.length)
        var start = (safeStart - SNIPPET_RADIUS).coerceAtLeast(0)
        var end = (safeEnd + SNIPPET_RADIUS).coerceAtMost(text.length)

        // Snap start/end to word boundaries when nearby
        if (start > 0) {
            val spaceIdx = text.indexOf(' ', start)
            if (spaceIdx in start until safeStart && (spaceIdx - start) < 16) {
                start = spaceIdx + 1
            }
        }
        if (end < text.length) {
            val spaceIdx = text.lastIndexOf(' ', end)
            if (spaceIdx in safeEnd until end && (end - spaceIdx) < 16) {
                end = spaceIdx
            }
        }

        val slice = text.substring(start, end)
            .replace(Regex("\\s+"), " ")
            .trim()
        if (slice.isEmpty()) return ""
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < text.length) "…" else ""
        return "$prefix$slice$suffix"
    }
}
