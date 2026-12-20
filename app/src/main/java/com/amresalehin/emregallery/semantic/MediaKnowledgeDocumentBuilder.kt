package com.amresalehin.emregallery.semantic

import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.data.ExifMetadataCache
import com.amresalehin.emregallery.data.MediaClassifier
import com.amresalehin.emregallery.data.MediaItem
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class MediaKnowledgeDocument(
    val mediaUri: String,
    val fullText: String,
    val chunks: List<String>,
    val contentHash: String
)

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
        maxChunks: Int = 32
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

        val cleanBody = extractedText.replace(Regex("\\s+"), " ").trim()
        val fullText = if (cleanBody.isNotBlank()) "$header\nContent: $cleanBody" else header
        val chunks = chunkDocument(
            header = header,
            ocrText = cleanBody,
            chunkWordLimit = chunkWordLimit,
            chunkWordOverlap = chunkWordOverlap
        ).take(maxChunks.coerceAtLeast(1))

        val hash = sha256Hex("file-v1|$fullText")
        return MediaKnowledgeDocument(
            mediaUri = canonicalUri,
            fullText = fullText,
            chunks = chunks,
            contentHash = hash
        )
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

    private fun sha256Hex(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
