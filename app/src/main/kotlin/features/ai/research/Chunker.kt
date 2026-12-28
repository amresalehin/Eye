package com.amresalehin.emregallery.ai.research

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
 */
object ResearchContentChunker {

    const val DEFAULT_MAX_TOKENS = 256
    const val DEFAULT_MAX_WORD_LENGTH = 500
    private const val HEADING_SNIP_CHARS = 100

    // CJK characters count as 1 token each; non-CJK runs split on whitespace.
    private val TOKEN_REGEX = Regex(
        """[\u2e80-\u2fdf\u3001-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff\uac00-\ud7af\uff00-\uffef]|[^\s\u2e80-\u2fdf\u3001-\u30ff\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff\uac00-\ud7af\uff00-\uffef]+"""
    )
    private val MD_HEADING_REGEX = Regex("""^(#{1,6})\s+(.+?)\s*$""")
    private val PAGE_MARKER_REGEX = Regex("""^---\s*Page\s+(\d+)\s*---$""", RegexOption.IGNORE_CASE)
    private val ORG_HEADING_REGEX = Regex("""^(\*+)\s+(.*)$""")
    private val ORG_TODO_KEYWORDS = setOf("TODO", "DONE", "NEXT", "WAITING", "CANCELLED", "CANCELED", "IN-PROGRESS")
    private val ORG_PRIORITY_REGEX = Regex("""^\[#([A-Z])\]\s+(.*)$""")
    private val ORG_TAGS_REGEX = Regex("""^(.*?)\s+:([A-Za-z0-9_@#%]+(?::[A-Za-z0-9_@#%]+)*):\s*$""")
    private val SEPARATORS = listOf("\n\n", "\n", "!", "?", ".", " ", "\t")

    fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        return TOKEN_REGEX.findAll(text).map { it.value }.toList()
    }

    fun tokenCount(text: String): Int {
        if (text.isBlank()) return 0
        var count = 0
        for (m in TOKEN_REGEX.findAll(text)) {
            count++
        }
        return count
    }

    fun removeLongWords(text: String, maxWordLength: Int = DEFAULT_MAX_WORD_LENGTH): String {
        if (text.length <= maxWordLength) return text
        val sb = StringBuilder(text.length)
        var i = 0
        val n = text.length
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

    /**
     * Heading-ancestry-preserving Markdown chunker ported from `MarkdownToEntries`.
     */
    fun chunkMarkdown(
        content: String,
        filePath: String,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ResearchDocumentChunk> {
        val cleanContent = content.replace("\u0000", "").trim()
        if (cleanContent.isEmpty()) return emptyList()

        val lines = cleanContent.split("\n")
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
        for (idx in lines.indices) {
            val line = lines[idx]
            val trimmed = line.trim()
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inCodeFence = !inCodeFence
                currentBody.append(line).append('\n')
                continue
            }

            val pageMatch = if (!inCodeFence) PAGE_MARKER_REGEX.matchEntire(trimmed) else null
            if (pageMatch != null) {
                flushSection()
                currentPage = "Page ${pageMatch.groupValues[1]}"
                currentHeading = buildCurrentHeading()
                currentStartLine = idx + 1
                continue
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
        val cleanContent = content.replace("\u0000", "").trim()
        if (cleanContent.isEmpty()) return emptyList()

        val lines = cleanContent.split("\n")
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

        for (idx in lines.indices) {
            val line = lines[idx]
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

    fun chunkPlainText(
        content: String,
        filePath: String,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ResearchDocumentChunk> {
        val clean = content.replace("\u0000", "").trim()
        if (clean.isEmpty()) return emptyList()
        val draft = SectionDraft(
            heading = filePath.substringAfterLast('/'),
            compiled = clean,
            raw = clean,
            startLine = 1
        )
        return splitDraftsIntoChunks(listOf(draft), filePath, maxTokens, zoneId)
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

    private fun splitDraftsIntoChunks(
        drafts: List<SectionDraft>,
        filePath: String,
        maxTokens: Int,
        zoneId: ZoneId
    ): List<ResearchDocumentChunk> {
        val out = ArrayList<ResearchDocumentChunk>()
        var globalIdx = 0
        for (draft in drafts) {
            val pieces = recursiveTokenSplit(draft.compiled, maxTokens.coerceAtLeast(32))
            var lastOffset = 0
            for ((pieceIdx, rawPiece) in pieces.withIndex()) {
                val trimmedPiece = rawPiece.trim()
                if (trimmedPiece.isEmpty()) continue

                var lineNum = draft.startLine
                val posInRaw = draft.raw.indexOf(trimmedPiece, lastOffset)
                if (posInRaw >= 0) {
                    lineNum = draft.startLine + draft.raw.substring(0, posInRaw).count { it == '\n' }
                    lastOffset = posInRaw + trimmedPiece.length
                }

                val withHeading = if (pieceIdx > 0 && draft.heading.isNotBlank()) {
                    val snipped = if (draft.heading.length > HEADING_SNIP_CHARS) {
                        draft.heading.takeLast(HEADING_SNIP_CHARS)
                    } else {
                        draft.heading
                    }
                    "$snipped\n$trimmedPiece"
                } else {
                    trimmedPiece
                }

                val sanitized = removeLongWords(withHeading).replace("\u0000", "").trim()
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
        return out
    }

    internal fun recursiveTokenSplit(text: String, maxTokens: Int, sepIdx: Int = 0): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        if (tokenCount(clean) <= maxTokens) return listOf(clean)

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
        for (part in parts) {
            val candidate = if (buffer.isEmpty()) part else "$buffer$sep$part"
            if (tokenCount(candidate) <= maxTokens) {
                if (buffer.isNotEmpty()) buffer.append(sep)
                buffer.append(part)
            } else {
                if (buffer.isNotEmpty()) {
                    result += buffer.toString().trim()
                    buffer.clear()
                }
                if (tokenCount(part) <= maxTokens) {
                    buffer.append(part)
                } else {
                    result += recursiveTokenSplit(part, maxTokens, sepIdx + 1)
                }
            }
        }
        if (buffer.isNotEmpty()) {
            result += buffer.toString().trim()
        }
        return result.filter { it.isNotEmpty() }
    }
}