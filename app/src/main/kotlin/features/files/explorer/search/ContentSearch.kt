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
                    stripXmlOrHtmlTags(raw, maxChars = Int.MAX_VALUE)
                }
                in WORD_ZIP_EXTENSIONS -> extractWordDocxText(file, maxChars = Int.MAX_VALUE, maxEntryBytes = Int.MAX_VALUE)
                in EXCEL_ZIP_EXTENSIONS -> extractExcelXlsxText(file, maxChars = Int.MAX_VALUE, maxEntryBytes = Int.MAX_VALUE)
                in PPT_ZIP_EXTENSIONS -> extractPowerPointPptxText(file, maxChars = Int.MAX_VALUE, maxEntryBytes = Int.MAX_VALUE)
                in ODF_ZIP_EXTENSIONS -> extractOpenDocumentText(file, ext, maxChars = Int.MAX_VALUE, maxEntryBytes = Int.MAX_VALUE)
                in EPUB_EXTENSIONS -> extractEpubText(file, maxChars = Int.MAX_VALUE, maxEntryBytes = Int.MAX_VALUE)
                in PDF_EXTENSIONS -> extractPdfText(file, maxChars = Int.MAX_VALUE, maxFileBytes = Long.MAX_VALUE)
                else -> readPlainTextUncapped(file) ?: ""
            }
        } catch (_: OutOfMemoryError) {
            ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun availableHeapBytes(): Long {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
        return (rt.maxMemory() - used).coerceAtLeast(0L)
    }

    private fun readPlainTextUncapped(file: File): String? {
        val len = file.length()
        if (len <= 0L) return null
        // Avoid triggering an Android LMK/OOM kill if a single raw file exceeds 25% of free JVM heap
        val safeMaxBytes = (availableHeapBytes() / 4L).coerceAtLeast(8L * 1024L * 1024L)
        val readLimit = minOf(len, safeMaxBytes)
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
        return if (len <= readLimit) {
            file.bufferedReader(charset).use { it.readText() }
        } else {
            val maxChars = (readLimit / 2L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val sb = StringBuilder(minOf(maxChars, 65_536))
            val buf = CharArray(8192)
            file.bufferedReader(charset).use { reader ->
                while (sb.length < maxChars) {
                    val toRead = minOf(buf.size, maxChars - sb.length)
                    val n = reader.read(buf, 0, toRead)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                }
            }
            sb.toString()
        }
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
                in WORD_ZIP_EXTENSIONS -> extractWordDocxText(file)
                in EXCEL_ZIP_EXTENSIONS -> extractExcelXlsxText(file)
                in PPT_ZIP_EXTENSIONS -> extractPowerPointPptxText(file)
                in ODF_ZIP_EXTENSIONS -> extractOpenDocumentText(file, ext)
                in EPUB_EXTENSIONS -> extractEpubText(file)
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

    private val TRAILING_NUMBER_REGEX = Regex("""(\d+)(?=\.[^.]+$)""")
    private val PPT_SLIDE_NUM_REGEX = Regex("""ppt/slides/slide(\d+)\.xml$""", RegexOption.IGNORE_CASE)
    private val PPT_NOTES_NUM_REGEX = Regex("""ppt/notesSlides/notesSlide(\d+)\.xml$""", RegexOption.IGNORE_CASE)
    private val XLSX_SHEET_NUM_REGEX = Regex("""xl/worksheets/sheet(\d+)\.xml$""", RegexOption.IGNORE_CASE)
    private val XLSX_SHEET_NAME_REGEX = Regex("""<sheet\b[^>]*\bname="([^"]+)"[^>]*/?>""", RegexOption.IGNORE_CASE)
    private val XLSX_CELL_TYPE_REGEX = Regex("""\bt="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val WORD_HEADING_STYLE_REGEX = Regex("""<w:pStyle\b[^>]*\bw:val="(Heading\s*\d+|Title|Subtitle)"""", RegexOption.IGNORE_CASE)
    private val WORD_PAGE_BREAK_REGEX = Regex("""<w:br\b[^>]*\bw:type="page"|<w:lastRenderedPageBreak\b""", RegexOption.IGNORE_CASE)
    private val ODF_NAME_ATTR_REGEX = Regex("""(?:draw|table):name="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val OPF_MANIFEST_ITEM_REGEX = Regex("""<item\b([^>]*)/?>""", RegexOption.IGNORE_CASE)
    private val OPF_SPINE_ITEMREF_REGEX = Regex("""<itemref\b[^>]*\bidref="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val XML_ID_ATTR_REGEX = Regex("""\bid="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val XML_HREF_ATTR_REGEX = Regex("""\bhref="([^"]+)"""", RegexOption.IGNORE_CASE)

    /**
     * Iterative, zero-recursion XML element scanner (`<tag attrs>body</tag>`).
     * Immune to regex backtracking StackOverflowError on multi-megabyte Office/EPUB XML files.
     */
    private inline fun forEachXmlElement(
        xml: String,
        tagName: String,
        action: (attrs: String, body: String) -> Boolean
    ) {
        val openPrefix = "<$tagName"
        val closeTag = "</$tagName>"
        val n = xml.length
        var pos = 0
        while (pos < n) {
            val start = xml.indexOf(openPrefix, pos, ignoreCase = true)
            if (start < 0) break
            val afterName = start + openPrefix.length
            if (afterName >= n) break
            val delim = xml[afterName]
            if (delim != '>' && delim != '/' && !delim.isWhitespace()) {
                pos = afterName
                continue
            }
            val openEnd = xml.indexOf('>', afterName)
            if (openEnd < 0) break
            if (xml[openEnd - 1] == '/') {
                pos = openEnd + 1
                continue
            }
            val attrs = xml.substring(afterName, openEnd)
            val bodyStart = openEnd + 1
            val closeIdx = xml.indexOf(closeTag, bodyStart, ignoreCase = true)
            if (closeIdx < 0) break
            val body = xml.substring(bodyStart, closeIdx)
            pos = closeIdx + closeTag.length
            if (!action(attrs, body)) break
        }
    }

    private fun findFirstXmlElementBody(xml: String, tagName: String): String? {
        var found: String? = null
        forEachXmlElement(xml, tagName) { _, body ->
            found = body
            false
        }
        return found
    }

    private fun readZipEntryUtf8(zip: ZipFile, entry: java.util.zip.ZipEntry, maxEntryBytes: Int): String? {
        val heapSafeCap = (availableHeapBytes() / 6L).coerceIn(4L * 1024L * 1024L, Int.MAX_VALUE.toLong()).toInt()
        val effectiveCap = minOf(maxEntryBytes, heapSafeCap)
        val raw = zip.getInputStream(entry).use { input ->
            readStreamBounded(input, effectiveCap)
        }
        return if (raw.isEmpty()) null else String(raw, StandardCharsets.UTF_8)
    }

    private fun appendBounded(sb: StringBuilder, text: String, maxChars: Int) {
        if (text.isEmpty() || sb.length >= maxChars) return
        val remaining = maxChars - sb.length
        if (text.length > remaining) {
            sb.append(text, 0, remaining)
        } else {
            sb.append(text)
        }
    }

    /**
     * Extracts Word (.docx/.docm/.dotx) text preserving headings (`--- Section: <title> ---`)
     * and explicit page breaks (`--- Page Break ---`).
     */
    private fun extractWordDocxText(
        file: File,
        maxChars: Int = MAX_EXTRACTED_CHARS,
        maxEntryBytes: Int = MAX_PLAIN_TEXT_READ_BYTES
    ): String {
        val sb = StringBuilder(4096)
        ZipFile(file).use { zip ->
            val docEntry = zip.getEntry("word/document.xml")
            if (docEntry != null) {
                val xml = readZipEntryUtf8(zip, docEntry, maxEntryBytes).orEmpty()
                if (xml.isNotEmpty()) {
                    var matchedParagraphs = false
                    forEachXmlElement(xml, "w:p") { _, pBody ->
                        if (sb.length >= maxChars) return@forEachXmlElement false
                        matchedParagraphs = true
                        val hasPageBreak = WORD_PAGE_BREAK_REGEX.containsMatchIn(pBody)
                        if (hasPageBreak && sb.isNotEmpty()) {
                            appendBounded(sb, "\n--- Page Break ---\n", maxChars)
                        }
                        val paraText = stripXmlOrHtmlTags(pBody, maxChars)
                        if (paraText.isNotEmpty()) {
                            val isHeading = WORD_HEADING_STYLE_REGEX.containsMatchIn(pBody)
                            if (isHeading && paraText.length <= 160) {
                                if (sb.isNotEmpty()) appendBounded(sb, "\n\n", maxChars)
                                appendBounded(sb, "--- Section: $paraText ---\n", maxChars)
                            } else {
                                if (sb.isNotEmpty() && sb[sb.length - 1] != '\n') appendBounded(sb, "\n", maxChars)
                                appendBounded(sb, paraText, maxChars)
                                appendBounded(sb, "\n", maxChars)
                            }
                        }
                        true
                    }
                    if (!matchedParagraphs) {
                        appendBounded(sb, stripXmlOrHtmlTags(xml, maxChars), maxChars)
                    }
                }
            }
            // Also include headers/footers if space remains
            val extras = zip.entries().asSequence()
                .filter {
                    !it.isDirectory &&
                        (it.name.startsWith("word/header", ignoreCase = true) ||
                            it.name.startsWith("word/footer", ignoreCase = true)) &&
                        it.name.endsWith(".xml", ignoreCase = true)
                }
                .sortedBy { it.name }
                .toList()
            for (entry in extras) {
                if (sb.length >= maxChars) break
                val xml = readZipEntryUtf8(zip, entry, maxEntryBytes) ?: continue
                val text = stripXmlOrHtmlTags(xml, maxChars)
                if (text.isNotBlank()) {
                    if (sb.isNotEmpty()) appendBounded(sb, "\n", maxChars)
                    appendBounded(sb, text, maxChars)
                }
            }
        }
        return sb.toString().trim()
    }

    /**
     * Extracts PowerPoint (.pptx/.pptm/.potx) slide-by-slide in numeric order with speaker notes,
     * emitting `--- Slide N ---` markers so each slide becomes its own section.
     */
    private fun extractPowerPointPptxText(
        file: File,
        maxChars: Int = MAX_EXTRACTED_CHARS,
        maxEntryBytes: Int = MAX_PLAIN_TEXT_READ_BYTES
    ): String {
        val sb = StringBuilder(4096)
        ZipFile(file).use { zip ->
            val slides = mutableListOf<Pair<Int, java.util.zip.ZipEntry>>()
            val notesByNum = hashMapOf<Int, java.util.zip.ZipEntry>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                PPT_SLIDE_NUM_REGEX.find(entry.name)?.groupValues?.get(1)?.toIntOrNull()?.let { num ->
                    slides += num to entry
                } ?: PPT_NOTES_NUM_REGEX.find(entry.name)?.groupValues?.get(1)?.toIntOrNull()?.let { num ->
                    notesByNum[num] = entry
                }
            }
            slides.sortBy { it.first }
            for ((slideNum, entry) in slides) {
                if (sb.length >= maxChars) break
                val slideXml = readZipEntryUtf8(zip, entry, maxEntryBytes) ?: continue
                val slideText = stripXmlOrHtmlTags(slideXml, maxChars)
                val notesText = notesByNum[slideNum]?.let { nEntry ->
                    readZipEntryUtf8(zip, nEntry, maxEntryBytes)?.let { stripXmlOrHtmlTags(it, maxChars) }
                }.orEmpty()
                if (slideText.isNotEmpty() || notesText.isNotEmpty()) {
                    if (sb.isNotEmpty()) appendBounded(sb, "\n\n", maxChars)
                    appendBounded(sb, "--- Slide $slideNum ---\n", maxChars)
                    if (slideText.isNotEmpty()) appendBounded(sb, slideText, maxChars)
                    if (notesText.isNotEmpty()) {
                        if (slideText.isNotEmpty()) appendBounded(sb, "\n", maxChars)
                        appendBounded(sb, "Notes: $notesText", maxChars)
                    }
                }
            }
        }
        return sb.toString().trim()
    }

    /**
     * Extracts Excel (.xlsx/.xlsm/.xltx) worksheet-by-worksheet, resolving shared strings and
     * real sheet names from `xl/workbook.xml` into `--- Sheet: <Name> ---` sections.
     */
    private fun extractExcelXlsxText(
        file: File,
        maxChars: Int = MAX_EXTRACTED_CHARS,
        maxEntryBytes: Int = MAX_PLAIN_TEXT_READ_BYTES
    ): String {
        val sb = StringBuilder(4096)
        ZipFile(file).use { zip ->
            val sharedStrings = ArrayList<String>()
            zip.getEntry("xl/sharedStrings.xml")?.let { ssEntry ->
                val ssXml = readZipEntryUtf8(zip, ssEntry, maxEntryBytes).orEmpty()
                forEachXmlElement(ssXml, "si") { _, siBody ->
                    sharedStrings += stripXmlOrHtmlTags(siBody, maxChars)
                    true
                }
            }

            val sheetNames = ArrayList<String>()
            zip.getEntry("xl/workbook.xml")?.let { wbEntry ->
                val wbXml = readZipEntryUtf8(zip, wbEntry, maxEntryBytes).orEmpty()
                for (m in XLSX_SHEET_NAME_REGEX.findAll(wbXml)) {
                    val decoded = stripXmlOrHtmlTags(m.groupValues[1], 256)
                    if (decoded.isNotEmpty()) sheetNames += decoded
                }
            }

            val sheets = mutableListOf<Pair<Int, java.util.zip.ZipEntry>>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                XLSX_SHEET_NUM_REGEX.find(entry.name)?.groupValues?.get(1)?.toIntOrNull()?.let { num ->
                    sheets += num to entry
                }
            }
            sheets.sortBy { it.first }

            if (sheets.isEmpty() && sharedStrings.isNotEmpty()) {
                // Minimal workbook with only sharedStrings.xml
                for (s in sharedStrings) {
                    if (sb.length >= maxChars) break
                    if (s.isNotEmpty()) {
                        if (sb.isNotEmpty()) appendBounded(sb, "\n", maxChars)
                        appendBounded(sb, s, maxChars)
                    }
                }
                return sb.toString().trim()
            }

            for ((idx, pair) in sheets.withIndex()) {
                if (sb.length >= maxChars) break
                val (sheetNum, entry) = pair
                val sheetXml = readZipEntryUtf8(zip, entry, maxEntryBytes) ?: continue
                val sheetLabel = sheetNames.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: "Sheet $sheetNum"
                val sheetBuf = StringBuilder()
                var matchedRows = false
                forEachXmlElement(sheetXml, "row") { _, rowBody ->
                    if (sb.length + sheetBuf.length >= maxChars) return@forEachXmlElement false
                    matchedRows = true
                    val rowCells = ArrayList<String>()
                    forEachXmlElement(rowBody, "c") { attrs, body ->
                        val cellType = XLSX_CELL_TYPE_REGEX.find(attrs)?.groupValues?.get(1)
                        val cellText = when (cellType) {
                            "s" -> {
                                val ssIdx = findFirstXmlElementBody(body, "v")?.trim()?.toIntOrNull()
                                if (ssIdx != null && ssIdx in sharedStrings.indices) sharedStrings[ssIdx] else ""
                            }
                            "inlineStr" -> stripXmlOrHtmlTags(body, maxChars)
                            else -> findFirstXmlElementBody(body, "v")?.trim()
                                ?: stripXmlOrHtmlTags(body, maxChars)
                        }
                        if (cellText.isNotEmpty()) rowCells += cellText
                        true
                    }
                    if (rowCells.isNotEmpty()) {
                        if (sheetBuf.isNotEmpty()) sheetBuf.append('\n')
                        sheetBuf.append(rowCells.joinToString(" | "))
                    }
                    true
                }
                if (!matchedRows) {
                    val fallback = stripXmlOrHtmlTags(sheetXml, maxChars)
                    if (fallback.isNotEmpty()) sheetBuf.append(fallback)
                }
                if (sheetBuf.isNotEmpty()) {
                    if (sb.isNotEmpty()) appendBounded(sb, "\n\n", maxChars)
                    val header = if (sheetLabel.startsWith("Sheet ", ignoreCase = true)) {
                        "--- $sheetLabel ---\n"
                    } else {
                        "--- Sheet: $sheetLabel ---\n"
                    }
                    appendBounded(sb, header, maxChars)
                    appendBounded(sb, sheetBuf.toString(), maxChars)
                }
            }
        }
        return sb.toString().trim()
    }

    /**
     * Extracts OpenDocument (.odt/.odp/.ods) text with slide, sheet, or heading section markers.
     */
    private fun extractOpenDocumentText(
        file: File,
        ext: String,
        maxChars: Int = MAX_EXTRACTED_CHARS,
        maxEntryBytes: Int = MAX_PLAIN_TEXT_READ_BYTES
    ): String {
        val sb = StringBuilder(4096)
        ZipFile(file).use { zip ->
            val contentEntry = zip.getEntry("content.xml") ?: return ""
            val xml = readZipEntryUtf8(zip, contentEntry, maxEntryBytes) ?: return ""
            when (ext) {
                "odp" -> {
                    var slideIdx = 0
                    forEachXmlElement(xml, "draw:page") { attrs, body ->
                        if (sb.length >= maxChars) return@forEachXmlElement false
                        slideIdx++
                        val name = ODF_NAME_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim()
                        val text = stripXmlOrHtmlTags(body, maxChars)
                        if (text.isNotEmpty()) {
                            if (sb.isNotEmpty()) appendBounded(sb, "\n\n", maxChars)
                            val marker = if (!name.isNullOrBlank()) "--- Slide $slideIdx: $name ---\n" else "--- Slide $slideIdx ---\n"
                            appendBounded(sb, marker, maxChars)
                            appendBounded(sb, text, maxChars)
                        }
                        true
                    }
                }
                "ods" -> {
                    var sheetIdx = 0
                    forEachXmlElement(xml, "table:table") { attrs, body ->
                        if (sb.length >= maxChars) return@forEachXmlElement false
                        sheetIdx++
                        val name = ODF_NAME_ATTR_REGEX.find(attrs)?.groupValues?.get(1)?.trim()
                        val text = stripXmlOrHtmlTags(body, maxChars)
                        if (text.isNotEmpty()) {
                            if (sb.isNotEmpty()) appendBounded(sb, "\n\n", maxChars)
                            val marker = if (!name.isNullOrBlank()) "--- Sheet: $name ---\n" else "--- Sheet $sheetIdx ---\n"
                            appendBounded(sb, marker, maxChars)
                            appendBounded(sb, text, maxChars)
                        }
                        true
                    }
                }
                else -> {
                    var pos = 0
                    val n = xml.length
                    while (pos < n && sb.length < maxChars) {
                        val nextH = xml.indexOf("<text:h", pos, ignoreCase = true)
                        val nextP = xml.indexOf("<text:p", pos, ignoreCase = true)
                        val start = when {
                            nextH >= 0 && nextP >= 0 -> minOf(nextH, nextP)
                            nextH >= 0 -> nextH
                            nextP >= 0 -> nextP
                            else -> break
                        }
                        val isH = start == nextH
                        val closeTag = if (isH) "</text:h>" else "</text:p>"
                        val openEnd = xml.indexOf('>', start + 7)
                        if (openEnd < 0) break
                        if (xml[openEnd - 1] == '/') {
                            pos = openEnd + 1
                            continue
                        }
                        val closeIdx = xml.indexOf(closeTag, openEnd + 1, ignoreCase = true)
                        if (closeIdx < 0) break
                        val text = stripXmlOrHtmlTags(xml.substring(openEnd + 1, closeIdx), maxChars)
                        pos = closeIdx + closeTag.length
                        if (text.isNotEmpty()) {
                            if (isH && text.length <= 160) {
                                if (sb.isNotEmpty()) appendBounded(sb, "\n\n", maxChars)
                                appendBounded(sb, "--- Section: $text ---\n", maxChars)
                            } else {
                                if (sb.isNotEmpty() && sb[sb.length - 1] != '\n') appendBounded(sb, "\n", maxChars)
                                appendBounded(sb, text, maxChars)
                                appendBounded(sb, "\n", maxChars)
                            }
                        }
                    }
                }
            }
            if (sb.isEmpty()) {
                appendBounded(sb, stripXmlOrHtmlTags(xml, maxChars), maxChars)
            }
        }
        return sb.toString().trim()
    }

    /**
     * Extracts EPUB (.epub) chapter-by-chapter following OPF spine order when available,
     * emitting `--- Chapter N: <Title> ---` markers.
     */
    private fun extractEpubText(
        file: File,
        maxChars: Int = MAX_EXTRACTED_CHARS,
        maxEntryBytes: Int = MAX_PLAIN_TEXT_READ_BYTES
    ): String {
        val sb = StringBuilder(4096)
        ZipFile(file).use { zip ->
            val allEntries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val entryByName = allEntries.associateBy { it.name }
            val orderedChapters = ArrayList<java.util.zip.ZipEntry>()

            // Try OPF spine reading order first
            val opfEntry = allEntries.firstOrNull { it.name.endsWith(".opf", ignoreCase = true) }
            if (opfEntry != null) {
                val opfDir = opfEntry.name.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                val opfXml = readZipEntryUtf8(zip, opfEntry, maxEntryBytes).orEmpty()
                val manifestById = hashMapOf<String, String>()
                for (m in OPF_MANIFEST_ITEM_REGEX.findAll(opfXml)) {
                    val attrs = m.groupValues[1]
                    val id = XML_ID_ATTR_REGEX.find(attrs)?.groupValues?.get(1) ?: continue
                    val href = XML_HREF_ATTR_REGEX.find(attrs)?.groupValues?.get(1) ?: continue
                    manifestById[id] = opfDir + href.substringBefore('#')
                }
                for (m in OPF_SPINE_ITEMREF_REGEX.findAll(opfXml)) {
                    val path = manifestById[m.groupValues[1]] ?: continue
                    val chapterEntry = entryByName[path] ?: continue
                    if (chapterEntry.name.endsWith(".xhtml", ignoreCase = true) ||
                        chapterEntry.name.endsWith(".html", ignoreCase = true) ||
                        chapterEntry.name.endsWith(".htm", ignoreCase = true)
                    ) {
                        orderedChapters += chapterEntry
                    }
                }
            }

            if (orderedChapters.isEmpty()) {
                orderedChapters += allEntries
                    .filter {
                        it.name.endsWith(".xhtml", ignoreCase = true) ||
                            it.name.endsWith(".html", ignoreCase = true) ||
                            it.name.endsWith(".htm", ignoreCase = true)
                    }
                    .sortedWith(compareBy<java.util.zip.ZipEntry> {
                        TRAILING_NUMBER_REGEX.find(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
                    }.thenBy { it.name })
            }

            var chapterNum = 0
            for (entry in orderedChapters) {
                if (sb.length >= maxChars) break
                val html = readZipEntryUtf8(zip, entry, maxEntryBytes) ?: continue
                val text = stripXmlOrHtmlTags(html, maxChars)
                if (text.isBlank()) continue
                chapterNum++
                val rawTitle = (findFirstXmlElementBody(html, "h1")
                    ?: findFirstXmlElementBody(html, "title")
                    ?: findFirstXmlElementBody(html, "h2"))
                    ?.let { stripXmlOrHtmlTags(it, 120) }.orEmpty()
                val marker = if (rawTitle.isNotBlank() && rawTitle.length <= 100) {
                    "--- Chapter $chapterNum: $rawTitle ---\n"
                } else {
                    "--- Chapter $chapterNum ---\n"
                }
                if (sb.isNotEmpty()) appendBounded(sb, "\n\n", maxChars)
                appendBounded(sb, marker, maxChars)
                appendBounded(sb, text, maxChars)
            }
        }
        return sb.toString().trim()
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
    internal fun stripXmlOrHtmlTags(xml: String, maxChars: Int = MAX_EXTRACTED_CHARS): String {
        if (xml.isEmpty()) return ""
        val sb = StringBuilder(minOf(xml.length, minOf(maxChars, 65_536)))
        var i = 0
        val n = xml.length
        var inTag = false
        var lastWasSpace = true
        while (i < n && sb.length < maxChars) {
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
    private val PDF_OBJ_HEADER_REGEX = Regex("""(\d+)\s+\d+\s+obj\b""")
    private val PDF_TYPE_PAGE_REGEX = Regex("""/Type\s*/Page\b""")
    private val PDF_CONTENTS_SINGLE_REGEX = Regex("""/Contents\s+(\d+)\s+\d+\s+R\b""")
    private val PDF_CONTENTS_ARRAY_REGEX = Regex("""/Contents\s*\[([^\]]+)\]""")
    private val PDF_REF_REGEX = Regex("""(\d+)\s+\d+\s+R\b""")

    internal fun extractPdfText(
        file: File,
        maxChars: Int = MAX_EXTRACTED_CHARS,
        maxFileBytes: Long = MAX_PDF_FILE_BYTES
    ): String {
        val len = file.length()
        if (len <= 0L || len > maxFileBytes) return ""
        // Never allocate full-file byte[] + Latin-1 String on giant PDFs (prevents Android LMK/OOM kills).
        // If a PDF exceeds safe in-memory headroom, stream-scan its content streams in 2MB windows.
        val safeInMemoryPdfLimit = minOf(24L * 1024L * 1024L, (availableHeapBytes() / 6L).coerceAtLeast(4L * 1024L * 1024L))
        if (len > safeInMemoryPdfLimit) {
            return extractLargePdfTextStreaming(file, maxChars)
        }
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

        // 2. Iteratively map /Type /Page objects -> content stream object IDs (zero regex backtracking)
        val streamObjToPageNum = hashMapOf<Int, Int>()
        var pageCounter = 0
        var scanPos = 0
        val rawLen = rawLatin1.length
        while (scanPos < rawLen) {
            val typeIdx = rawLatin1.indexOf("/Page", scanPos)
            if (typeIdx < 0) break
            scanPos = typeIdx + 5
            // Ensure "/Page" is not "/Pages" or "/PageMode" etc.
            if (scanPos < rawLen && rawLatin1[scanPos].isLetter()) continue
            val dictStart = rawLatin1.lastIndexOf("<<", typeIdx)
            val dictEnd = rawLatin1.indexOf(">>", scanPos)
            if (dictStart < 0 || dictEnd < 0 || (dictEnd - dictStart) > 8192) continue
            val dict = rawLatin1.substring(dictStart + 2, dictEnd)
            if (!PDF_TYPE_PAGE_REGEX.containsMatchIn(dict)) continue
            pageCounter++
            val single = PDF_CONTENTS_SINGLE_REGEX.find(dict)
            if (single != null) {
                single.groupValues[1].toIntOrNull()?.let { objId ->
                    streamObjToPageNum.putIfAbsent(objId, pageCounter)
                }
            } else {
                val arr = PDF_CONTENTS_ARRAY_REGEX.find(dict)
                if (arr != null) {
                    for (ref in PDF_REF_REGEX.findAll(arr.groupValues[1])) {
                        ref.groupValues[1].toIntOrNull()?.let { objId ->
                            streamObjToPageNum.putIfAbsent(objId, pageCounter)
                        }
                    }
                }
            }
            scanPos = dictEnd + 2
        }

        // 3. Scan PDF content streams (both plain and FlateDecode)
        val pageBuffers = sortedMapOf<Int, StringBuilder>()
        val unmappedStreams = ArrayList<String>()
        var pos = 0
        val total = bytes.size
        var totalExtractedChars = out.length
        while (pos < total && totalExtractedChars < maxChars) {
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
                val streamBuf = StringBuilder()
                extractPdfOperatorsText(contentStr, streamBuf, maxChars - totalExtractedChars)
                val streamText = streamBuf.toString().trim()
                if (streamText.isNotEmpty()) {
                    totalExtractedChars += streamText.length
                    val objId = PDF_OBJ_HEADER_REGEX.findAll(dictLookback).lastOrNull()
                        ?.groupValues?.get(1)?.toIntOrNull()
                    val mappedPage = if (objId != null) streamObjToPageNum[objId] else null
                    if (mappedPage != null) {
                        val pb = pageBuffers.getOrPut(mappedPage) { StringBuilder() }
                        if (pb.isNotEmpty()) pb.append('\n')
                        pb.append(streamText)
                    } else {
                        unmappedStreams += streamText
                    }
                }
            }
        }

        if (pageBuffers.isNotEmpty()) {
            for ((pageNum, pb) in pageBuffers) {
                if (out.length >= maxChars) break
                if (out.isNotEmpty()) appendBounded(out, "\n\n", maxChars)
                appendBounded(out, "--- Page $pageNum ---\n", maxChars)
                appendBounded(out, pb.toString().trim(), maxChars)
            }
            for (extra in unmappedStreams) {
                if (out.length >= maxChars) break
                if (out.isNotEmpty()) appendBounded(out, "\n\n", maxChars)
                appendBounded(out, extra, maxChars)
            }
        } else if (unmappedStreams.size > 1) {
            for ((idx, streamText) in unmappedStreams.withIndex()) {
                if (out.length >= maxChars) break
                if (out.isNotEmpty()) appendBounded(out, "\n\n", maxChars)
                appendBounded(out, "--- Page ${idx + 1} ---\n", maxChars)
                appendBounded(out, streamText, maxChars)
            }
        } else if (unmappedStreams.size == 1) {
            if (out.isNotEmpty()) appendBounded(out, "\n", maxChars)
            appendBounded(out, unmappedStreams[0], maxChars)
        }
        return out.toString().trim()
    }

    /**
     * Memory-bounded streaming PDF text extractor for huge PDFs (>24 MB or tight JVM heap).
     * Reads the PDF in 2 MB sliding windows so multi-hundred-megabyte textbooks never trigger OOM/LMK kills.
     */
    private fun extractLargePdfTextStreaming(file: File, maxChars: Int): String {
        val out = StringBuilder(4096)
        var pageNum = 0
        val windowBytes = 2 * 1024 * 1024
        val overlapBytes = 64 * 1024
        val buf = ByteArray(windowBytes)
        var carry = ByteArray(0)
        FileInputStream(file).use { input ->
            // Verify %PDF- header from first chunk
            var firstChunk = true
            while (out.length < maxChars) {
                val n = input.read(buf)
                if (n <= 0) break
                if (firstChunk) {
                    firstChunk = false
                    val head = String(buf, 0, minOf(16, n), StandardCharsets.ISO_8859_1)
                    if (!head.contains("%PDF-")) return ""
                }
                val combined = if (carry.isEmpty()) {
                    buf.copyOf(n)
                } else {
                    ByteArray(carry.size + n).also {
                        System.arraycopy(carry, 0, it, 0, carry.size)
                        System.arraycopy(buf, 0, it, carry.size, n)
                    }
                }
                val str = String(combined, StandardCharsets.ISO_8859_1)
                var pos = 0
                val total = combined.size
                while (pos < total && out.length < maxChars) {
                    val streamIdx = str.indexOf("stream", pos)
                    if (streamIdx < 0) break
                    if (streamIdx >= 3 && str.substring(streamIdx - 3, streamIdx) == "end") {
                        pos = streamIdx + 6
                        continue
                    }
                    var dataStart = streamIdx + 6
                    if (dataStart < total && combined[dataStart] == '\r'.code.toByte()) dataStart++
                    if (dataStart < total && combined[dataStart] == '\n'.code.toByte()) dataStart++
                    else {
                        pos = streamIdx + 6
                        continue
                    }
                    val endIdx = str.indexOf("endstream", dataStart)
                    if (endIdx < 0) break
                    val streamLen = (endIdx - dataStart).coerceAtLeast(0)
                    pos = endIdx + 9
                    if (streamLen == 0) continue
                    val dictLookback = str.substring((streamIdx - 256).coerceAtLeast(0), streamIdx)
                    if (dictLookback.contains("/Subtype/Image") || dictLookback.contains("/Subtype /Image")) continue
                    val isFlate = dictLookback.contains("/FlateDecode") ||
                        (streamLen >= 2 && (combined[dataStart].toInt() and 0xFF) == 0x78 &&
                            ((combined[dataStart + 1].toInt() and 0xFF) in setOf(0x01, 0x5E, 0x9C, 0xDA)))
                    val contentBytes = if (isFlate) {
                        inflatePdfStream(combined, dataStart, streamLen) ?: continue
                    } else if (streamLen <= MAX_PDF_STREAM_INFLATE_BYTES) {
                        combined.copyOfRange(dataStart, dataStart + streamLen)
                    } else {
                        continue
                    }
                    val contentStr = String(contentBytes, StandardCharsets.ISO_8859_1)
                    if (contentStr.contains("Tj") || contentStr.contains("TJ") || contentStr.contains("BT")) {
                        val streamBuf = StringBuilder()
                        extractPdfOperatorsText(contentStr, streamBuf, maxChars - out.length)
                        val streamText = streamBuf.toString().trim()
                        if (streamText.isNotEmpty()) {
                            pageNum++
                            if (out.isNotEmpty()) appendBounded(out, "\n\n", maxChars)
                            appendBounded(out, "--- Page $pageNum ---\n", maxChars)
                            appendBounded(out, streamText, maxChars)
                        }
                    }
                }
                val keepStart = maxOf(pos, total - overlapBytes).coerceAtMost(total)
                carry = if (keepStart < total) combined.copyOfRange(keepStart, total) else ByteArray(0)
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

    private fun extractPdfOperatorsText(content: String, out: StringBuilder, maxChars: Int = MAX_EXTRACTED_CHARS) {
        var i = 0
        val n = content.length
        while (i < n && out.length < maxChars) {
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
