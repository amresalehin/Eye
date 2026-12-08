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
 * Synthesizes a unified NotebookLM-style knowledge document for any MediaStore item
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
        chunkWordLimit: Int = CHUNK_WORD_LIMIT,
        chunkWordOverlap: Int = CHUNK_WORD_OVERLAP
    ): MediaKnowledgeDocument {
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

            val cleanAlbums = albumNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            if (cleanAlbums.isNotEmpty()) {
                append(". Albums: ").append(cleanAlbums.joinToString(", "))
            }

            val allTags = buildList {
                addAll(customTags)
                if (aiAnalysis != null && aiAnalysis.isCompleted) {
                    addAll(aiAnalysis.tags)
                }
            }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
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
        val hash = sha256Hex(fullText)
        return MediaKnowledgeDocument(
            mediaUri = item.uri,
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
        val combined = "$header. Text: $ocrText"
        val words = combined.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size <= limit) {
            return listOf(combined)
        }

        // Chunk 0 carries the full metadata header + opening OCR text; subsequent chunks
        // carry a short anchor + overlapping OCR windows so long screenshots/documents remain
        // fully searchable without losing context.
        val chunks = ArrayList<String>()
        val shortAnchor = header.take(180)
        val ocrWords = ocrText.split(Regex("\\s+")).filter { it.isNotBlank() }
        chunks.add(words.take(limit).joinToString(" "))

        val step = (limit - overlap).coerceAtLeast(40)
        var start = step
        while (start < ocrWords.size && chunks.size < 8) {
            val end = minOf(start + limit, ocrWords.size)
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
