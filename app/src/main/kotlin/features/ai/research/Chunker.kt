package com.amresalehin.emre.ai.research

import java.security.MessageDigest
import java.time.ZoneId
import java.util.Locale

data class ResearchDocumentChunk(
    val compiled: String,
    val raw: String,
    val heading: String,
    val filePath: String,
    val lineNumber: Int,
    val chunkIndex: Int,
    val contentHash: String,
    val extractedDatesMillis: List<Long> = emptyList(),
    val tags: List<String> = emptyList(),
    val todoState: String? = null
)

data class ResearchChunkDiff(
    val toAdd: List<ResearchDocumentChunk>,
    val unchangedHashes: Set<String>,
    val toDeleteHashes: Set<String>
)

/**
 * Native Kotlin port & mobile optimization of Khoj's content processors:
 * - `TextToEntries` (CJK-aware tokenizer, runaway-word stripper, recursive separator splitter, hash diffing)
 * - `MarkdownToEntries` (heading-ancestry preserving hierarchical splitter + `#line=N` tracking)
 * - `OrgToEntries` / `OrgNode` (full Emacs Org-mode parser: levels, TODO/DONE, priorities, `:tags:`, timestamps)
 * - Large-document pre-splitting: splits multi-page PDFs on page markers and pre-splits huge sections
 *   along paragraph/line/sentence boundaries before recursive chunking, keeping time & memory strictly O(N).
 */
object ResearchContentChunker {

    const val DEFAULT_MAX_TOKENS = 256
    const val DEFAULT_MAX_WORD_LENGTH = 500
    internal const val PRE_SPLIT_SEGMENT_CHARS = 16_384
    private const val HEADING_SNIP_CHARS = 100

    // CJK characters count as 1 token each; non-CJK runs split on whitespace.
    private val TOKEN_REGEX = Regex(
        """[\u2e80-\u2fdf\u3001-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff\uac00-\ud7af\uff00-\uffef]|[^\s\u2e80-\u2fdf\u3001-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff\uac00-\ud7af\uff00-\uffef]+"""
    )
    private val MD_HEADING_REGEX = Regex("""^(#{1,6})\s+(.+?)\s*$""")
    private val PAGE_MARKER_REGEX = Regex("""^(?:---\s*Page\s+(\d+)\s*---|\[Page\s+(\d+)\])$""", RegexOption.IGNORE_CASE)
    private val STRUCTURAL_MARKER_REGEX = Regex(
        """^---\s*(Slide|Sheet|Chapter|Section)(?:\s+(\d+))?(?:\s*:\s*(.+?))?\s*---$""",
        RegexOption.IGNORE_CASE
    )
    private val ORG_HEADING_REGEX = Regex("""^(\*+)\s+(.*)$""")
    private val ORG_TODO_KEYWORDS = setOf("TODO", "DONE", "NEXT", "WAITING", "CANCELLED", "CANCELED", "IN-PROGRESS")
    private val ORG_PRIORITY_REGEX = Regex("""^\[#([A-Z])\]\s+(.*)$""")
    private val ORG_TAGS_REGEX = Regex("""^(.*?)\s+:([A-Za-z0-9_@#%]+(?::[A-Za-z0-9_@#%]+)*):\s*$""")
    private val SEPARATORS = listOf("\n\n", "\n", "!", "?", ".", " ", "\t")

    private fun isCjkTokenChar(ch: Char): Boolean {
        val code = ch.code
        return (code in 0x2E80..0x2FDF) ||
            (code in 0x3001..0x30FF) ||
            (code in 0x3400..0x4DBF) ||
            (code in 0x4E00..0x9FFF) ||
            (code in 0xF900..0xFAFF) ||
            (code in 0xAC00..0xD7AF) ||
            (code in 0xFF00..0xFFEF)
    }

    fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return TOKEN_REGEX.findAll(text).map { it.value }.toList()
    }

    /**
     * Zero-allocation O(N) CJK-aware token counter matching [TOKEN_REGEX] semantics.
     */
    fun tokenCount(text: String): Int = tokenCountBounded(text, Int.MAX_VALUE)

    /**
     * Counts tokens up to [limit] + 1, allowing O(1) early exit on huge strings.
     */
    private fun tokenCountBounded(text: String, limit: Int): Int {
        val n = text.length
        if (n == 0) return 0
        var count = 0
        var i = 0
        while (i < n) {
            val ch = text[i]
            if (ch.isWhitespace()) {
                i++
            } else if (isCjkTokenChar(ch)) {
                count++
                if (count > limit) return count
                i++
            } else {
                count++
                if (count > limit) return count
                i++
                while (i < n) {
                    val next = text[i]
                    if (next.isWhitespace() || isCjkTokenChar(next)) break
                    i++
                }
            }
        }
        return count
    }

    fun removeLongWords(text: String, maxWordLength: Int = DEFAULT_MAX_WORD_LENGTH): String {
        val n = text.length
        if (n <= maxWordLength) return text
        // Fast scan: if no single word exceeds maxWordLength, return original string with zero allocation.
        var hasLongWord = false
        var runLen = 0
        for (i in 0 until n) {
            if (text[i].isWhitespace()) {
                runLen = 0
            } else {
                runLen++
                if (runLen > maxWordLength) {
                    hasLongWord = true
                    break
                }
            }
        }
        if (!hasLongWord) return text

        val sb = StringBuilder(n)
        var i = 0
        while (i < n) {
            if (text[i].isWhitespace()) {
                sb.append(text[i])
                i++
            } else {
                val start = i
                while (i < n && !text[i].isWhitespace()) i++
                if (i - start <= maxWordLength) {
                    sb.append(text, start, i)
                }
            }
        }
        return sb.toString()
    }

    /**
     * Pre-splits large text into bounded coarse segments along natural boundaries
     * (`\n\n` -> `\n` -> sentence punctuation -> whitespace) BEFORE recursive token splitting,
     * preventing peak memory spikes and keeping chunking O(N) on multi-megabyte documents.
     */
    internal fun preSplitLargeText(
        text: String,
        targetSegmentChars: Int = PRE_SPLIT_SEGMENT_CHARS
    ): List<String> {
        val n = text.length
        if (n <= targetSegmentChars) return listOf(text)
        val segments = ArrayList<String>((n / targetSegmentChars) + 2)
        val minAdvance = (targetSegmentChars / 2).coerceAtLeast(256)
        var start = 0
        while (start < n) {
            val remaining = n - start
            if (remaining <= targetSegmentChars) {
                val tail = text.substring(start).trim()
                if (tail.isNotEmpty()) segments.add(tail)
                break
            }
            val windowEnd = start + targetSegmentChars
            val searchFloor = start + minAdvance
            var splitAt = -1

            // 1. Prefer paragraph boundary (\n\n)
            val paraIdx = text.lastIndexOf("\n\n", windowEnd)
            if (paraIdx >= searchFloor) {
                splitAt = paraIdx + 2
            }
            // 2. Fall back to single line boundary (\n)
            if (splitAt < 0) {
                val lineIdx = text.lastIndexOf('\n', windowEnd)
                if (lineIdx >= searchFloor) {
                    splitAt = lineIdx + 1
                }
            }
            // 3. Fall back to sentence end (. / ! / ? followed by whitespace)
            if (splitAt < 0) {
                var pos = windowEnd
                while (pos > searchFloor) {
                    val c = text[pos - 1]
                    if ((c == '.' || c == '!' || c == '?') && pos < n && text[pos].isWhitespace()) {
                        splitAt = pos
                        break
                    }
                    pos--
                }
            }
            // 4. Fall back to whitespace boundary
            if (splitAt < 0) {
                var pos = windowEnd
                while (pos > searchFloor) {
                    if (text[pos].isWhitespace()) {
                        splitAt = pos + 1
                        break
                    }
                    pos--
                }
            }
            // 5. Hard cut if no whitespace exists in window
            if (splitAt <= start) {
                splitAt = windowEnd
            }

            val piece = text.substring(start, splitAt).trim()
            if (piece.isNotEmpty()) segments.add(piece)
            start = splitAt
            while (start < n && (text[start] == '\n' || text[start] == '\r')) {
                start++
            }
        }
        return segments
    }

    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val hex = CharArray(digest.size * 2)
        val chars = "0123456789abcdef"
        for (i in digest.indices) {
            val b = digest[i].toInt() and 0xFF
            hex[i * 2] = chars[b ushr 4]
            hex[i * 2 + 1] = chars[b and 0x0F]
        }
        return String(hex)
    }

    fun chunkFile(
        content: String,
        filePath: String,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ResearchDocumentChunk> {
        val ext = filePath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "md", "markdown", "mdx" -> chunkMarkdown(content, filePath, maxTokens, zoneId)
            "org" -> chunkOrgMode(content, filePath, maxTokens, zoneId)
            else -> chunkPlainText(content, filePath, maxTokens, zoneId)
        }
    }

    private inline fun forEachLineIndexed(text: String, action: (lineIndex: Int, line: String) -> Unit) {
        val n = text.length
        var start = 0
        var lineIndex = 0
        while (start <= n) {
            val nl = text.indexOf('\n', start)
            if (nl < 0) {
                action(lineIndex, text.substring(start))
                break
            } else {
                action(lineIndex, text.substring(start, nl))
                start = nl + 1
                lineIndex++
            }
        }
    }

    /**
     * Heading-ancestry-preserving Markdown chunker ported from `MarkdownToEntries`.
     */
    fun chunkMarkdown(
        content: String,
        filePath: String,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ResearchDocumentChunk> {
        val cleanContent = if ('\u0000' in content) content.replace("\u0000", "").trim() else content.trim()
        if (cleanContent.isEmpty()) return emptyList()

        val ancestry = linkedMapOf<Int, String>()
        val sections = ArrayList<SectionDraft>()

        var currentPage: String? = null
        var currentHeading = ""
        var currentStartLine = 1
        var currentAncestryPrefix = ""
        val currentBody = StringBuilder()

        fun buildCurrentHeading(): String {
            val trail = ancestry.values.joinToString(" > ")
            return when {
                currentPage != null && trail.isNotBlank() -> "$currentPage · $trail"
                currentPage != null -> currentPage!!
                else -> trail
            }
        }

        fun flushSection() {
            val bodyText = currentBody.toString().trim()
            if (bodyText.isNotEmpty() || currentHeading.isNotEmpty()) {
                val compiled = buildString {
                    if (currentAncestryPrefix.isNotBlank()) {
                        append(currentAncestryPrefix)
                        if (bodyText.isNotEmpty()) append("\n")
                    }
                    append(bodyText)
                }.trim()
                if (compiled.isNotEmpty()) {
                    sections += SectionDraft(
                        heading = currentHeading.ifBlank { filePath.substringAfterLast('/') },
                        compiled = compiled,
                        raw = bodyText.ifEmpty { compiled },
                        startLine = currentStartLine
                    )
                }
            }
            currentBody.clear()
        }

        var inCodeFence = false
        forEachLineIndexed(cleanContent) { idx, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inCodeFence = !inCodeFence
                currentBody.append(line).append('\n')
                return@forEachLineIndexed
            }

            val pageMatch = if (!inCodeFence) PAGE_MARKER_REGEX.matchEntire(trimmed) else null
            if (pageMatch != null) {
                flushSection()
                val pageNum = pageMatch.groupValues[1].ifEmpty { pageMatch.groupValues[2] }
                currentPage = "Page $pageNum"
                currentHeading = buildCurrentHeading()
                currentStartLine = idx + 1
                return@forEachLineIndexed
            }

            val headingMatch = if (!inCodeFence) MD_HEADING_REGEX.matchEntire(line) else null
            if (headingMatch != null) {
                flushSection()
                val level = headingMatch.groupValues[1].length
                val title = headingMatch.groupValues[2].trim()
                val keysToRemove = ancestry.keys.filter { it >= level }
                keysToRemove.forEach { ancestry.remove(it) }
                ancestry[level] = title
                currentHeading = buildCurrentHeading()
                currentAncestryPrefix = ancestry.entries.joinToString("\n") { (lvl, t) ->
                    "${"#".repeat(lvl)} $t"
                }
                currentStartLine = idx + 1
            } else {
                currentBody.append(line).append('\n')
            }
        }
        flushSection()

        return splitDraftsIntoChunks(sections, filePath, maxTokens, zoneId)
    }

    /**
     * Full Emacs Org-mode parser ported from Khoj `orgnode.py` + `org_to_entries.py`.
     */
    fun chunkOrgMode(
        content: String,
        filePath: String,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ResearchDocumentChunk> {
        val cleanContent = if ('\u0000' in content) content.replace("\u0000", "").trim() else content.trim()
        if (cleanContent.isEmpty()) return emptyList()

        val ancestry = linkedMapOf<Int, String>()
        val sections = ArrayList<SectionDraft>()

        var currentHeading = ""
        var currentTodo: String? = null
        var currentTags: List<String> = emptyList()
        var currentStartLine = 1
        var currentPrefix = ""
        val currentBody = StringBuilder()

        fun flushOrgNode() {
            val bodyText = currentBody.toString().trim()
            if (bodyText.isNotEmpty() || currentHeading.isNotEmpty()) {
                val compiled = buildString {
                    if (currentPrefix.isNotBlank()) {
                        append(currentPrefix)
                        if (bodyText.isNotEmpty()) append("\n")
                    }
                    append(bodyText)
                }.trim()
                if (compiled.isNotEmpty()) {
                    sections += SectionDraft(
                        heading = currentHeading.ifBlank { filePath.substringAfterLast('/') },
                        compiled = compiled,
                        raw = bodyText.ifEmpty { compiled },
                        startLine = currentStartLine,
                        tags = currentTags,
                        todoState = currentTodo
                    )
                }
            }
            currentBody.clear()
        }

        forEachLineIndexed(cleanContent) { idx, line ->
            val match = ORG_HEADING_REGEX.matchEntire(line)
            if (match != null) {
                flushOrgNode()
                val level = match.groupValues[1].length
                var rest = match.groupValues[2].trim()

                // Extract trailing :tag1:tag2:
                var parsedTags = emptyList<String>()
                val tagMatch = ORG_TAGS_REGEX.matchEntire(rest)
                if (tagMatch != null) {
                    rest = tagMatch.groupValues[1].trim()
                    parsedTags = tagMatch.groupValues[2].split(':').filter { it.isNotBlank() }
                }

                // Extract leading TODO keyword
                var todo: String? = null
                val firstSpace = rest.indexOf(' ')
                if (firstSpace > 0) {
                    val candidate = rest.substring(0, firstSpace)
                    if (candidate in ORG_TODO_KEYWORDS) {
                        todo = candidate
                        rest = rest.substring(firstSpace + 1).trim()
                    }
                } else if (rest in ORG_TODO_KEYWORDS) {
                    todo = rest
                    rest = ""
                }

                // Strip priority cookie [#A]
                val prioMatch = ORG_PRIORITY_REGEX.matchEntire(rest)
                if (prioMatch != null) {
                    rest = prioMatch.groupValues[2].trim()
                }

                val keysToRemove = ancestry.keys.filter { it >= level }
                keysToRemove.forEach { ancestry.remove(it) }
                ancestry[level] = rest.ifBlank { todo ?: "Untitled" }

                currentHeading = ancestry.values.joinToString(" > ")
                currentTodo = todo
                currentTags = parsedTags
                currentStartLine = idx + 1
                currentPrefix = buildString {
                    append(ancestry.entries.joinToString("\n") { (lvl, t) -> "${"*".repeat(lvl)} $t" })
                    if (todo != null) append(" [$todo]")
                    if (parsedTags.isNotEmpty()) append(" :${parsedTags.joinToString(":")}:")
                }
            } else {
                currentBody.append(line).append('\n')
            }
        }
        flushOrgNode()

        return splitDraftsIntoChunks(sections, filePath, maxTokens, zoneId)
    }

    /**
     * Plain-text / PDF / Office chunker. Pre-splits on PDF page markers (`--- Page N ---` /
     * `--- Page Break ---`) when present, and pre-splits large unheaded documents into bounded
     * coarse segments before recursive token splitting.
     */
    fun chunkPlainText(
        content: String,
        filePath: String,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ResearchDocumentChunk> {
        val clean = if ('\u0000' in content) content.replace("\u0000", "").trim() else content.trim()
        if (clean.isEmpty()) return emptyList()

        val defaultHeading = filePath.substringAfterLast('/')
        val hasStructuralMarkers = clean.contains("--- ", ignoreCase = false) ||
            clean.contains("[Page ", ignoreCase = true)
        if (!hasStructuralMarkers) {
            val draft = SectionDraft(
                heading = defaultHeading,
                compiled = clean,
                raw = clean,
                startLine = 1
            )
            return splitDraftsIntoChunks(listOf(draft), filePath, maxTokens, zoneId)
        }

        val sections = ArrayList<SectionDraft>()
        val body = StringBuilder()
        var currentHeading = defaultHeading
        var currentStartLine = 1
        var implicitPage = 1

        fun flushSection() {
            val text = body.toString().trim()
            if (text.isNotEmpty()) {
                sections += SectionDraft(
                    heading = currentHeading,
                    compiled = text,
                    raw = text,
                    startLine = currentStartLine
                )
            }
            body.clear()
        }

        forEachLineIndexed(clean) { idx, line ->
            val trimmed = line.trim()
            if (trimmed.equals("--- Page Break ---", ignoreCase = true)) {
                flushSection()
                implicitPage++
                currentHeading = "Page $implicitPage"
                currentStartLine = idx + 1
                return@forEachLineIndexed
            }
            val pageMatch = PAGE_MARKER_REGEX.matchEntire(trimmed)
            if (pageMatch != null) {
                flushSection()
                val pageNum = pageMatch.groupValues[1].ifEmpty { pageMatch.groupValues[2] }
                currentHeading = "Page $pageNum"
                pageNum.toIntOrNull()?.let { implicitPage = it }
                currentStartLine = idx + 1
                return@forEachLineIndexed
            }
            val structMatch = STRUCTURAL_MARKER_REGEX.matchEntire(trimmed)
            if (structMatch != null) {
                flushSection()
                val kind = structMatch.groupValues[1].replaceFirstChar { it.uppercaseChar() }
                val num = structMatch.groupValues[2].trim()
                val title = structMatch.groupValues[3].trim()
                currentHeading = when {
                    kind.equals("Section", ignoreCase = true) && title.isNotEmpty() -> title
                    num.isNotEmpty() && title.isNotEmpty() -> "$kind $num: $title"
                    num.isNotEmpty() -> "$kind $num"
                    title.isNotEmpty() -> "$kind: $title"
                    else -> kind
                }
                currentStartLine = idx + 1
                return@forEachLineIndexed
            }
            body.append(line).append('\n')
        }
        flushSection()

        if (sections.isEmpty()) {
            sections += SectionDraft(
                heading = defaultHeading,
                compiled = clean,
                raw = clean,
                startLine = 1
            )
        }
        return splitDraftsIntoChunks(sections, filePath, maxTokens, zoneId)
    }

    fun diffChunks(
        previousHashes: Set<String>,
        currentChunks: List<ResearchDocumentChunk>
    ): ResearchChunkDiff {
        val currentHashes = currentChunks.map { it.contentHash }.toSet()
        val toAdd = currentChunks.filter { it.contentHash !in previousHashes }
        val unchanged = currentHashes intersect previousHashes
        val toDelete = previousHashes - currentHashes
        return ResearchChunkDiff(toAdd = toAdd, unchangedHashes = unchanged, toDeleteHashes = toDelete)
    }

    private data class SectionDraft(
        val heading: String,
        val compiled: String,
        val raw: String,
        val startLine: Int,
        val tags: List<String> = emptyList(),
        val todoState: String? = null
    )

    private fun countNewlinesBetween(text: String, fromIndex: Int, toIndex: Int): Int {
        var count = 0
        val end = toIndex.coerceAtMost(text.length)
        for (i in fromIndex.coerceAtLeast(0) until end) {
            if (text[i] == '\n') count++
        }
        return count
    }

    private fun splitDraftsIntoChunks(
        drafts: List<SectionDraft>,
        filePath: String,
        maxTokens: Int,
        zoneId: ZoneId
    ): List<ResearchDocumentChunk> {
        val out = ArrayList<ResearchDocumentChunk>()
        val safeMaxTokens = maxTokens.coerceAtLeast(32)
        var globalIdx = 0

        for (draft in drafts) {
            // Pre-split huge sections into bounded ~16KB segments BEFORE recursive token splitting.
            val coarseSegments = preSplitLargeText(draft.compiled, PRE_SPLIT_SEGMENT_CHARS)
            var lastOffset = 0
            var runningLine = draft.startLine
            var sectionPieceIdx = 0

            for (segment in coarseSegments) {
                val pieces = recursiveTokenSplit(segment, safeMaxTokens)
                for (rawPiece in pieces) {
                    val trimmedPiece = rawPiece.trim()
                    if (trimmedPiece.isEmpty()) continue

                    val posInRaw = draft.raw.indexOf(trimmedPiece, lastOffset)
                    val lineNum = if (posInRaw >= 0) {
                        runningLine += countNewlinesBetween(draft.raw, lastOffset, posInRaw)
                        val foundLine = runningLine
                        runningLine += countNewlinesBetween(draft.raw, posInRaw, posInRaw + trimmedPiece.length)
                        lastOffset = posInRaw + trimmedPiece.length
                        foundLine
                    } else {
                        runningLine
                    }

                    val withHeading = if (sectionPieceIdx > 0 && draft.heading.isNotBlank()) {
                        val snipped = if (draft.heading.length > HEADING_SNIP_CHARS) {
                            draft.heading.takeLast(HEADING_SNIP_CHARS)
                        } else {
                            draft.heading
                        }
                        "$snipped\n$trimmedPiece"
                    } else {
                        trimmedPiece
                    }
                    sectionPieceIdx++

                    val withoutLong = removeLongWords(withHeading)
                    val sanitized = if ('\u0000' in withoutLong) {
                        withoutLong.replace("\u0000", "").trim()
                    } else {
                        withoutLong.trim()
                    }
                    if (sanitized.isEmpty()) continue

                    out += ResearchDocumentChunk(
                        compiled = sanitized,
                        raw = trimmedPiece,
                        heading = draft.heading,
                        filePath = filePath,
                        lineNumber = lineNum,
                        chunkIndex = globalIdx++,
                        contentHash = sha256("$filePath\u0000$sanitized"),
                        extractedDatesMillis = ResearchQueryFilters.extractDatesMillis(sanitized, zoneId),
                        tags = draft.tags,
                        todoState = draft.todoState
                    )
                }
            }
        }
        return out
    }

    internal fun recursiveTokenSplit(text: String, maxTokens: Int, sepIdx: Int = 0): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (tokenCountBounded(clean, maxTokens) <= maxTokens) return listOf(clean)

        if (sepIdx >= SEPARATORS.size) {
            // Hard token-level fallback
            val tokens = tokenize(clean)
            return tokens.chunked(maxTokens).map { it.joinToString(" ") }
        }

        val sep = SEPARATORS[sepIdx]
        val parts = clean.split(sep)
        if (parts.size <= 1) {
            return recursiveTokenSplit(clean, maxTokens, sepIdx + 1)
        }

        val result = ArrayList<String>()
        val buffer = StringBuilder()
        var bufferTokens = 0
        for (part in parts) {
            val partTokens = tokenCountBounded(part, maxTokens)
            if (buffer.isEmpty()) {
                if (partTokens <= maxTokens) {
                    buffer.append(part)
                    bufferTokens = partTokens
                } else {
                    result += recursiveTokenSplit(part, maxTokens, sepIdx + 1)
                }
            } else if (partTokens <= maxTokens && bufferTokens + partTokens <= maxTokens) {
                buffer.append(sep).append(part)
                bufferTokens += partTokens
            } else {
                val flushed = buffer.toString().trim()
                if (flushed.isNotEmpty()) result += flushed
                buffer.setLength(0)
                bufferTokens = 0
                if (partTokens <= maxTokens) {
                    buffer.append(part)
                    bufferTokens = partTokens
                } else {
                    result += recursiveTokenSplit(part, maxTokens, sepIdx + 1)
                }
            }
        }
        if (buffer.isNotEmpty()) {
            val flushed = buffer.toString().trim()
            if (flushed.isNotEmpty()) result += flushed
        }
        return result
    }
}