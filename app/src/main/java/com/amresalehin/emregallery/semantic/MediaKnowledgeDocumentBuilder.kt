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

enum class KnowledgeFieldType(val id: String) {
    SEARCH_DOC("search_doc"),
    CAPTION("caption"),
    OCR("ocr");

    companion object {
        fun fromId(id: String?): KnowledgeFieldType =
            entries.firstOrNull { it.id == id } ?: SEARCH_DOC
    }
}

data class MediaKnowledgeDocument(
    val mediaUri: String,
    val fullText: String,
    val chunks: List<String>,
    val contentHash: String,
    val captionText: String = "",
    val ocrChunks: List<String> = emptyList()
)

/**
 * Synthesizes a unified NotebookLM-style knowledge document for any MediaStore item
 * by combining its temporal, spatial, people, album, folder, EXIF, OCR, and AI Vision
 * signals into clean semantic text + overlapping chunks for dense vector embedding,
 * while also producing isolated [captionText] and [ocrChunks] channels for noise-free
 * cross-media knowledge linking.
 */
object MediaKnowledgeDocumentBuilder {

    private const val CHUNK_WORD_LIMIT = 150
    private const val CHUNK_WORD_OVERLAP = 25
    private const val MAX_OCR_CHANNEL_CHUNKS = 6

    private val GENERIC_FOLDER_SEGMENTS = setOf(
        "dcim", "camera", "pictures", "photos", "screenshots", "screenshot",
        "download", "downloads", "movies", "videos", "whatsapp", "whatsapp images",
        "whatsapp video", "telegram", "instagram", "snapchat", "facebook", "messenger",
        "media", "images", "storage", "emulated", "0"
    )

    fun isMeaningfulFolderOrAlbumName(raw: String): Boolean {
        val cleaned = raw.trim().trim('/')
        if (cleaned.length < 3) return false
        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower in GENERIC_FOLDER_SEGMENTS) return false
        if (lower.startsWith("img_") || lower.startsWith("pxl_") || lower.startsWith("vid_") || lower.startsWith("dsc_")) {
            return false
        }
        return cleaned.any { it.isLetter() }
    }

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

        // Isolated CAPTION channel: title, description, tags, collections, meaningful folder/album names
        // (excludes generic filenames, EXIF camera, dates, and raw person names).
        val meaningfulFolderSegment = item.relativePath
            .trim()
            .trim('/')
            .split('/')
            .lastOrNull { isMeaningfulFolderOrAlbumName(it) }
            ?.replace('_', ' ')
            ?.replace('-', ' ')
        val meaningfulAlbums = cleanAlbums.filter { isMeaningfulFolderOrAlbumName(it) }
        val captionText = buildString {
            if (aiAnalysis != null && aiAnalysis.isCompleted) {
                if (aiAnalysis.title.isNotBlank()) append(aiAnalysis.title.trim()).append(". ")
                if (aiAnalysis.description.isNotBlank()) append(aiAnalysis.description.trim()).append(". ")
                if (aiAnalysis.suggestedCollections.isNotEmpty()) {
                    append("Collections: ").append(aiAnalysis.suggestedCollections.joinToString(", ")).append(". ")
                }
            }
            if (allTags.isNotEmpty()) {
                append("Tags: ").append(allTags.joinToString(", ")).append(". ")
            }
            if (meaningfulAlbums.isNotEmpty()) {
                append("Albums: ").append(meaningfulAlbums.joinToString(", ")).append(". ")
            }
            if (!meaningfulFolderSegment.isNullOrBlank()) {
                append("Folder: ").append(meaningfulFolderSegment).append('.')
            }
        }.trim()

        // Isolated OCR channel: pure extracted text chunked without metadata header boilerplate.
        val ocrChunks = chunkPureText(
            text = cleanOcr,
            chunkWordLimit = chunkWordLimit,
            chunkWordOverlap = chunkWordOverlap,
            maxChunks = MAX_OCR_CHANNEL_CHUNKS
        )

        val hash = sha256Hex("v3|$fullText|$captionText")
        return MediaKnowledgeDocument(
            mediaUri = item.uri,
            fullText = fullText,
            chunks = chunks,
            contentHash = hash,
            captionText = captionText,
            ocrChunks = ocrChunks
        )
    }

    internal fun chunkPureText(
        text: String,
        chunkWordLimit: Int = CHUNK_WORD_LIMIT,
        chunkWordOverlap: Int = CHUNK_WORD_OVERLAP,
        maxChunks: Int = MAX_OCR_CHANNEL_CHUNKS
    ): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        val limit = chunkWordLimit.coerceAtLeast(60)
        if (words.size <= limit) return listOf(words.joinToString(" "))
        val overlap = chunkWordOverlap.coerceIn(0, limit / 2)
        val step = (limit - overlap).coerceAtLeast(20)
        val out = ArrayList<String>()
        var start = 0
        while (start < words.size && out.size < maxChunks) {
            val end = minOf(start + limit, words.size)
            out.add(words.subList(start, end).joinToString(" "))
            if (end >= words.size) break
            start += step
        }
        return out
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
