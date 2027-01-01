package com.amresalehin.emre.ai.embeddings

import com.amresalehin.emre.ai.settings.AiMediaAnalysis
import com.amresalehin.emre.core.media.ExifMetadataCache
import com.amresalehin.emre.core.media.MediaClassifier
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.ai.research.ResearchContentChunker
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import com.amresalehin.emre.ai.gallery3d.*

data class MediaKnowledgeDocument(
    val mediaUri: String,
    val fullText: String,
    val chunks: List<String>,
    val contentHash: String,
    val title: String = "",
    val totalChunksBeforeCap: Int = chunks.size,
    val chunkHashes: List<String> = emptyList()
) {
    val isTruncated: Boolean get() = totalChunksBeforeCap > chunks.size
}

/**
 * Synthesizes a unified semantic knowledge document for any MediaStore item
 * by combining its temporal, spatial, people, album, folder, EXIF, OCR, and AI Vision
 * signals into clean semantic text + overlapping chunks for dense vector embedding.
 */
object MediaKnowledgeDocumentBuilder {

    private const val CHUNK_WORD_LIMIT = 150
    private const val CHUNK_WORD_OVERLAP = 25

    fun build(
        item: MediaItem,
        placeName: String? = null,
        peopleNames: Collection<String> = emptyList(),
        faceCount: Int = 0,
        albumNames: Collection<String> = emptyList(),
        customTags: Collection<String> = emptyList(),
        isFavorite: Boolean = false,
        ocrText: String? = null,
        aiAnalysis: AiMediaAnalysis? = null,
        exif: ExifMetadataCache.CachedExif? = null,
        userNote: String? = null,
        chunkWordLimit: Int = CHUNK_WORD_LIMIT,
        chunkWordOverlap: Int = CHUNK_WORD_OVERLAP
    ): MediaKnowledgeDocument {
        val cleanAlbums = albumNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val allTags = buildList {
            addAll(customTags)
            if (aiAnalysis != null && aiAnalysis.isCompleted) {
                addAll(aiAnalysis.tags)
            }
        }.map { it.trim() }.filter { it.isNotBlank() }.distinct()

        val header = buildString {
            val mediaKind = when {
                item.isVideo -> "Video"
                MediaClassifier.isGif(item) -> "GIF"
                item.relativePath.contains("screenshot", ignoreCase = true) ||
                    item.name.contains("screenshot", ignoreCase = true) -> "Screenshot"
                else -> "Photo"
            }
            append(mediaKind)
            if (isFavorite) append(" (Favorite)")
            append(": ").append(item.name)

            val folder = item.relativePath.trim().trim('/')
            if (folder.isNotBlank()) {
                append(". Folder: ").append(folder)
            }

            val ts = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
            if (ts > 0L) {
                val cal = Calendar.getInstance().apply { timeInMillis = ts }
                val dateFmt = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(Date(ts))
                val hour = cal.get(Calendar.HOUR_OF_DAY)
                val tod = when (hour) {
                    in 5..11 -> "morning"
                    in 12..16 -> "afternoon"
                    in 17..20 -> "evening"
                    else -> "night"
                }
                val season = when (cal.get(Calendar.MONTH) + 1) {
                    in 3..5 -> "spring"
                    in 6..8 -> "summer"
                    in 9..11 -> "autumn"
                    else -> "winter"
                }
                append(". Taken on ").append(dateFmt).append(", ").append(tod).append(", ").append(season)
            }

            if (!placeName.isNullOrBlank()) {
                append(". Location: ").append(placeName.trim())
            }

            val cleanPeople = peopleNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            if (cleanPeople.isNotEmpty()) {
                append(". People: ").append(cleanPeople.joinToString(", "))
            } else if (faceCount > 0) {
                val groupLabel = when {
                    faceCount == 1 -> "1 person"
                    faceCount == 2 -> "2 people (couple)"
                    else -> "$faceCount people (group)"
                }
                append(". Faces: ").append(groupLabel)
            }

            if (cleanAlbums.isNotEmpty()) {
                append(". Albums: ").append(cleanAlbums.joinToString(", "))
            }

            if (allTags.isNotEmpty()) {
                append(". Tags: ").append(allTags.joinToString(", "))
            }

            if (aiAnalysis != null && aiAnalysis.isCompleted) {
                if (aiAnalysis.suggestedCollections.isNotEmpty()) {
                    append(". Collections: ").append(aiAnalysis.suggestedCollections.joinToString(", "))
                }
                if (aiAnalysis.title.isNotBlank()) {
                    append(". Title: ").append(aiAnalysis.title.trim())
                }
                if (aiAnalysis.description.isNotBlank()) {
                    append(". Description: ").append(aiAnalysis.description.trim())
                }
            }

            if (exif != null && exif.cameraDisplayName.isNotBlank()) {
                append(". Camera: ").append(exif.cameraDisplayName)
            }

            val cleanNote = userNote?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            if (cleanNote.isNotBlank()) {
                append(". Note: ").append(cleanNote)
            }
        }.trim()

        val cleanOcr = ocrText?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        val fullText = if (cleanOcr.isNotBlank()) {
            "$header\nExtracted text: $cleanOcr"
        } else {
            header
        }

        val chunks = chunkDocument(
            header = header,
            ocrText = cleanOcr,
            chunkWordLimit = chunkWordLimit,
            chunkWordOverlap = chunkWordOverlap
        )

        val hashVersion = if (userNote.isNullOrBlank()) "v3" else "v4"
        val hash = sha256Hex("$hashVersion|$fullText")
        return MediaKnowledgeDocument(
            mediaUri = item.uri,
            fullText = fullText,
            chunks = chunks,
            contentHash = hash
        )
    }

    /**
     * Synthesizes a chunked semantic knowledge document for a local Markdown note,
     * PDF, Office document, or web clip using a canonical `file://` or `note://` URI.
     */
    private val MARKDOWN_HEADING_LINE_REGEX = Regex("""^#{1,6}\s+(.+?)\s*#*$""")
    private val PAGE_BREAK_LINE_REGEX = Regex("""^(?:---\s*Page\s+(\d+)\s*---|\[Page\s+(\d+)\]|Page\s+(\d+)\s*[:\-])$""", RegexOption.IGNORE_CASE)
    private val SENTENCE_SPLIT_REGEX = Regex("""(?<=[.!?])\s+""")
    private val HORIZONTAL_WS_REGEX = Regex("[ \t\u000B\r]+")
    private val MULTI_BLANK_LINE_REGEX = Regex("\n{3,}")

    private data class DocumentSection(
        val label: String?,
        val body: String
    )

    fun buildForFile(
        canonicalUri: String,
        fileName: String,
        folderPath: String = "",
        extractedText: String = "",
        sidecarDescription: String? = null,
        tags: Collection<String> = emptyList(),
        lastModifiedMillis: Long = 0L,
        chunkWordLimit: Int = CHUNK_WORD_LIMIT,
        chunkWordOverlap: Int = CHUNK_WORD_OVERLAP,
        maxChunks: Int = Int.MAX_VALUE
    ): MediaKnowledgeDocument {
        val cleanTags = tags.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val header = buildString {
            val isNote = canonicalUri.startsWith("note://", ignoreCase = true) ||
                fileName.endsWith(".md", ignoreCase = true) ||
                fileName.endsWith(".markdown", ignoreCase = true)
            append(if (isNote) "Note: " else "Document: ").append(fileName)
            if (folderPath.isNotBlank()) {
                append(". Folder: ").append(folderPath.trim())
            }
            if (lastModifiedMillis > 0L) {
                val dateFmt = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(Date(lastModifiedMillis))
                append(". Modified on ").append(dateFmt)
            }
            if (cleanTags.isNotEmpty()) {
                append(". Tags: ").append(cleanTags.joinToString(", "))
            }
            val cleanDesc = sidecarDescription?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            if (cleanDesc.isNotBlank()) {
                append(". Description: ").append(cleanDesc)
            }
        }.trim()

        // Khoj-ported content sanitization (strips >500-char runaway tokens/blobs) +
        // Org-mode / Markdown heading-ancestry chunking with metadata envelope.
        val normalizedBody = ResearchContentChunker.removeLongWords(extractedText)
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\u000C", "\n--- Page Break ---\n")
            .lines()
            .joinToString("\n") { it.replace(HORIZONTAL_WS_REGEX, " ").trimEnd() }
            .replace(MULTI_BLANK_LINE_REGEX, "\n\n")
            .trim()

        val fullText = if (normalizedBody.isNotBlank()) "$header\n\n$normalizedBody" else header
        val tokenBudget = chunkWordLimit.coerceAtLeast(60)
        val allChunks = if (normalizedBody.isBlank()) {
            listOf(header)
        } else {
            val lowerName = fileName.lowercase(Locale.ROOT)
            val khojChunks = when {
                lowerName.endsWith(".org") -> ResearchContentChunker.chunkOrgMode(
                    content = normalizedBody,
                    filePath = fileName,
                    maxTokens = tokenBudget
                )
                lowerName.endsWith(".md") || lowerName.endsWith(".markdown") -> ResearchContentChunker.chunkMarkdown(
                    content = normalizedBody,
                    filePath = fileName,
                    maxTokens = tokenBudget
                )
                else -> ResearchContentChunker.chunkPlainText(
                    content = normalizedBody,
                    filePath = fileName,
                    maxTokens = tokenBudget
                )
            }
            if (khojChunks.isEmpty()) listOf(header) else khojChunks.map { kc ->
                buildString {
                    appendLine("<document_metadata>")
                    append("sourceDocument: ").appendLine(fileName)
                    if (kc.heading.isNotBlank()) append("section: ").appendLine(kc.heading)
                    if (!kc.todoState.isNullOrBlank()) append("todo: ").appendLine(kc.todoState)
                    val mergedTags = (cleanTags + kc.tags).distinct()
                    if (mergedTags.isNotEmpty()) append("tags: ").appendLine(mergedTags.joinToString(", "))
                    appendLine("</document_metadata>")
                    append(kc.compiled)
                }
            }
        }
        val cappedChunks = allChunks.take(maxChunks.coerceAtLeast(1))
        val chunkHashes = cappedChunks.map { ResearchContentChunker.sha256(it) }

        val hash = sha256Hex("khoj-file-v4|$tokenBudget|$maxChunks|$fullText")
        return MediaKnowledgeDocument(
            mediaUri = canonicalUri,
            fullText = fullText,
            chunks = cappedChunks,
            contentHash = hash,
            title = fileName,
            totalChunksBeforeCap = allChunks.size,
            chunkHashes = chunkHashes
        )
    }

    /**
     * Structure-aware recursive text splitter (AnythingLLM-style):
     * 1. Parses Markdown headings (`#`..`######`) and PDF page markers into labeled sections
     *    carrying an active heading breadcrumb (`Heading > Subheading` or `Page N`).
     * 2. Splits each section recursively by paragraph -> line -> sentence -> word boundaries
     *    with configurable word overlap, keeping every chunk anchored with its document +
     *    section label so dense embeddings and LLM citations stay grounded.
     */
    internal fun chunkStructuredDocument(
        header: String,
        rawText: String,
        chunkWordLimit: Int = CHUNK_WORD_LIMIT,
        chunkWordOverlap: Int = CHUNK_WORD_OVERLAP
    ): List<String> {
        if (rawText.isBlank()) return listOf(header)

        val limit = chunkWordLimit.coerceAtLeast(60)
        val overlap = chunkWordOverlap.coerceIn(0, limit / 2)
        val sections = parseIntoSections(rawText)
        if (sections.isEmpty()) return listOf(header)

        // Emit AnythingLLM-style `<document_metadata>` header on every chunk
        // (matching Mintplex-Labs/anything-llm server/utils/TextSplitter/index.js `stringifyHeader`).
        val docName = header
            .substringAfter(": ", header)
            .substringBefore(". Folder:")
            .substringBefore(". Modified on")
            .substringBefore(". Tags:")
            .trim()
            .ifBlank { header.take(80) }
        val publishedStr = header
            .substringAfter("Modified on ", "")
            .substringBefore(".")
            .trim()
        val chunks = ArrayList<String>()

        for (section in sections) {
            val metaBlock = buildString {
                appendLine("<document_metadata>")
                append("sourceDocument: ").appendLine(docName)
                if (publishedStr.isNotBlank()) {
                    append("published: ").appendLine(publishedStr)
                }
                if (!section.label.isNullOrBlank()) {
                    append("section: ").appendLine(section.label)
                }
                append("</document_metadata>")
            }
            val prefixWords = countWords(metaBlock)
            val bodyBudget = (limit - prefixWords).coerceAtLeast(45)
            val effectiveOverlap = overlap.coerceAtMost(bodyBudget / 2)

            val pieces = splitTextRecursively(section.body, bodyBudget, effectiveOverlap)
            for (piece in pieces) {
                val trimmed = piece.trim()
                if (trimmed.isNotEmpty()) {
                    chunks.add("$metaBlock\n$trimmed")
                }
            }
        }

        return if (chunks.isEmpty()) listOf(header) else chunks
    }

    private fun parseIntoSections(rawText: String): List<DocumentSection> {
        val sections = ArrayList<DocumentSection>()
        val headingStack = ArrayDeque<Pair<Int, String>>()
        var currentPage: String? = null
        val buffer = StringBuilder()

        fun activeLabel(): String? {
            val headingPath = headingStack.joinToString(" > ") { it.second }.take(96)
            return when {
                currentPage != null && headingPath.isNotBlank() -> "$currentPage · $headingPath"
                currentPage != null -> currentPage
                headingPath.isNotBlank() -> headingPath
                else -> null
            }
        }

        fun flush() {
            val body = buffer.toString().trim()
            if (body.isNotEmpty()) {
                sections.add(DocumentSection(label = activeLabel(), body = body))
            }
            buffer.setLength(0)
        }

        var implicitPageCounter = 1
        for (line in rawText.lines()) {
            val trimmed = line.trim()
            if (trimmed == "--- Page Break ---") {
                flush()
                implicitPageCounter++
                currentPage = "Page $implicitPageCounter"
                continue
            }
            val pageMatch = PAGE_BREAK_LINE_REGEX.matchEntire(trimmed)
            if (pageMatch != null) {
                flush()
                val pageNum = pageMatch.groupValues.drop(1).firstOrNull { it.isNotBlank() }
                if (pageNum != null) {
                    currentPage = "Page $pageNum"
                    pageNum.toIntOrNull()?.let { implicitPageCounter = it }
                }
                continue
            }
            val headingMatch = MARKDOWN_HEADING_LINE_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                flush()
                val level = trimmed.takeWhile { it == '#' }.length
                val title = headingMatch.groupValues[1].trim().take(64)
                while (headingStack.isNotEmpty() && headingStack.last().first >= level) {
                    headingStack.removeLast()
                }
                if (title.isNotEmpty()) {
                    headingStack.addLast(level to title)
                }
                continue
            }
            if (buffer.isNotEmpty()) buffer.append('\n')
            buffer.append(line)
        }
        flush()
        return sections
    }

    private fun splitTextRecursively(text: String, maxWords: Int, overlapWords: Int): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (countWords(trimmed) <= maxWords) return listOf(trimmed)

        // Step 1: Split into atomic units by paragraphs -> lines -> sentences -> words
        val units = ArrayList<String>()
        for (para in trimmed.split(Regex("""\n\s*\n"""))) {
            val cleanPara = para.trim()
            if (cleanPara.isEmpty()) continue
            if (countWords(cleanPara) <= maxWords) {
                units.add(cleanPara)
                continue
            }
            for (line in cleanPara.lines()) {
                val cleanLine = line.trim()
                if (cleanLine.isEmpty()) continue
                if (countWords(cleanLine) <= maxWords) {
                    units.add(cleanLine)
                    continue
                }
                val sentences = cleanLine.split(SENTENCE_SPLIT_REGEX).map { it.trim() }.filter { it.isNotEmpty() }
                for (sent in sentences) {
                    if (countWords(sent) <= maxWords) {
                        units.add(sent)
                    } else {
                        // Last resort: slice long sentence by words
                        val words = sent.split(Regex("""\s+""")).filter { it.isNotEmpty() }
                        val step = (maxWords - overlapWords).coerceAtLeast(20)
                        var idx = 0
                        while (idx < words.size) {
                            val end = minOf(idx + maxWords, words.size)
                            units.add(words.subList(idx, end).joinToString(" "))
                            if (end >= words.size) break
                            idx += step
                        }
                    }
                }
            }
        }

        // Step 2: Pack atomic units into chunks up to maxWords with trailing overlap
        val out = ArrayList<String>()
        var current = ArrayList<String>()
        var currentWords = 0

        for (unit in units) {
            val uWords = countWords(unit)
            if (currentWords > 0 && currentWords + uWords > maxWords) {
                val joined = current.joinToString("\n")
                out.add(joined)

                // Carry tail overlap into next chunk
                val tailWords = joined.split(Regex("""\s+""")).filter { it.isNotEmpty() }
                val overlapText = if (overlapWords > 0 && tailWords.size > overlapWords) {
                    tailWords.takeLast(overlapWords).joinToString(" ")
                } else {
                    ""
                }
                current = ArrayList()
                currentWords = 0
                if (overlapText.isNotEmpty() && countWords(overlapText) + uWords <= maxWords) {
                    current.add(overlapText)
                    currentWords = countWords(overlapText)
                }
            }
            current.add(unit)
            currentWords += uWords
        }
        if (current.isNotEmpty()) {
            out.add(current.joinToString("\n"))
        }
        return out
    }

    private fun countWords(text: String): Int {
        if (text.isBlank()) return 0
        var count = 0
        var inWord = false
        for (ch in text) {
            if (ch.isWhitespace()) {
                inWord = false
            } else if (!inWord) {
                inWord = true
                count++
            }
        }
        return count
    }

    internal fun chunkDocument(
        header: String,
        ocrText: String,
        chunkWordLimit: Int = CHUNK_WORD_LIMIT,
        chunkWordOverlap: Int = CHUNK_WORD_OVERLAP
    ): List<String> {
        if (ocrText.isBlank()) {
            return listOf(header)
        }
        val limit = chunkWordLimit.coerceAtLeast(60)
        val overlap = chunkWordOverlap.coerceIn(0, limit / 2)
        val headerWords = header.split(Regex("\\s+")).filter { it.isNotBlank() }
        val ocrWords = ocrText.split(Regex("\\s+")).filter { it.isNotBlank() }
        val combined = "$header. Text: $ocrText"
        if (headerWords.size + 1 + ocrWords.size <= limit) {
            return listOf(combined)
        }

        // Chunk 0 carries the full metadata header + as many opening OCR words as fit
        // within `limit`. Subsequent chunks start at `firstOcrCount - overlap` (never
        // skipping OCR words regardless of header length) and budget the short anchor
        // inside `limit` so chunks stay within the encoder's token window.
        val chunks = ArrayList<String>()
        val firstOcrCount = (limit - headerWords.size - 1).coerceAtLeast(0).coerceAtMost(ocrWords.size)
        if (firstOcrCount > 0) {
            val openingOcr = ocrWords.subList(0, firstOcrCount).joinToString(" ")
            chunks.add("$header. Text: $openingOcr")
        } else {
            chunks.add(header)
        }

        val shortAnchor = header.take(180).trimEnd()
        val anchorWordCount = shortAnchor.split(Regex("\\s+")).count { it.isNotBlank() } + 1
        val bodyLimit = (limit - anchorWordCount).coerceAtLeast(40)
        val effectiveOverlap = overlap.coerceAtMost(bodyLimit / 2)
        val step = (bodyLimit - effectiveOverlap).coerceAtLeast(20)

        var start = if (firstOcrCount > 0) {
            (firstOcrCount - effectiveOverlap).coerceAtLeast(0)
        } else {
            0
        }

        while (start < ocrWords.size) {
            val end = minOf(start + bodyLimit, ocrWords.size)
            val body = ocrWords.subList(start, end).joinToString(" ")
            chunks.add("$shortAnchor. Text: $body")
            if (end >= ocrWords.size) break
            start += step
        }
        return chunks
    }

    fun buildSynthesizedMediaDocument(
        mediaUri: String,
        fileName: String,
        isVideo: Boolean = false,
        isGif: Boolean = false,
        isScreenshot: Boolean = false,
        capturedAtMillis: Long = 0L,
        placeName: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        peopleNames: Collection<String> = emptyList(),
        collections: Collection<String> = emptyList(),
        tags: Collection<String> = emptyList(),
        aiTitle: String? = null,
        aiDescription: String? = null,
        userNote: String? = null,
        ocrText: String? = null,
        transcriptText: String? = null,
        exif: ExifMetadataCache.CachedExif? = null,
        width: Int = 0,
        height: Int = 0,
        durationMillis: Long = 0L,
        sizeBytes: Long = 0L,
        chunkWordLimit: Int = CHUNK_WORD_LIMIT,
        chunkWordOverlap: Int = CHUNK_WORD_OVERLAP,
        maxChunks: Int = Int.MAX_VALUE
    ): MediaKnowledgeDocument {
        val cleanTitle = aiTitle?.trim()?.takeIf { it.isNotBlank() } ?: fileName
        val header = buildString {
            val kind = when {
                isVideo -> "Video"
                isGif -> "GIF"
                isScreenshot -> "Screenshot"
                else -> "Photo"
            }
            append(kind).append(": ").append(cleanTitle)
            if (capturedAtMillis > 0L) {
                val dateFmt = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(Date(capturedAtMillis))
                append(". Date: ").append(dateFmt)
            }
            if (!placeName.isNullOrBlank()) {
                append(". Location: ").append(placeName.trim())
            } else if (latitude != null && longitude != null) {
                append(". Coordinates: ").append(String.format(Locale.US, "%.4f, %.4f", latitude, longitude))
            }
            val cleanPeople = peopleNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            if (cleanPeople.isNotEmpty()) append(". People: ").append(cleanPeople.joinToString(", "))
            val cleanCols = collections.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            if (cleanCols.isNotEmpty()) append(". Collections: ").append(cleanCols.joinToString(", "))
            val cleanTags = tags.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            if (cleanTags.isNotEmpty()) append(". Tags: ").append(cleanTags.joinToString(", "))
            if (!aiDescription.isNullOrBlank()) append(". Description: ").append(aiDescription.trim())
            if (!userNote.isNullOrBlank()) append(". Note: ").append(userNote.trim())
            if (exif != null) {
                val cam = listOfNotNull(exif.make?.trim(), exif.model?.trim()).filter { it.isNotBlank() }.joinToString(" ")
                if (cam.isNotBlank()) append(". Camera: ").append(cam)
            }
        }
        val bodyText = listOfNotNull(
            ocrText?.trim()?.takeIf { it.isNotBlank() },
            transcriptText?.trim()?.takeIf { it.isNotBlank() }
        ).joinToString("\n\n")

        val allChunks = chunkDocument(
            header = header,
            ocrText = bodyText,
            chunkWordLimit = chunkWordLimit,
            chunkWordOverlap = chunkWordOverlap
        )
        val cappedChunks = if (maxChunks > 0 && allChunks.size > maxChunks) {
            allChunks.take(maxChunks)
        } else {
            allChunks
        }
        val fullText = if (bodyText.isNotBlank()) "$header\n\n$bodyText" else header
        val chunkHashes = cappedChunks.map { ResearchContentChunker.sha256(it) }
        return MediaKnowledgeDocument(
            mediaUri = mediaUri,
            fullText = fullText,
            chunks = cappedChunks,
            contentHash = sha256Hex(fullText),
            title = cleanTitle,
            totalChunksBeforeCap = allChunks.size,
            chunkHashes = chunkHashes
        )
    }

    private fun sha256Hex(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
