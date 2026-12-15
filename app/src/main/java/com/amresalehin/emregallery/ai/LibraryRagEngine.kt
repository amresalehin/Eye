package com.amresalehin.emregallery.ai

import android.content.Context
import com.amresalehin.emregallery.asr.TranscriptStore
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.MediaNoteStore
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.files.DocumentIndexStore
import com.amresalehin.emregallery.ocr.OcrResultStore
import com.amresalehin.emregallery.ocr.OcrSearchIndex
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ocr.vlm.LlamaCppBridge
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RagCitation(
    val id: String,
    val title: String,
    val snippet: String,
    val sourceKind: String, // "Media", "Transcript", "Document", "Note", "AI"
    val mediaItem: MediaItem? = null,
    val documentPath: String? = null,
    val timestampMs: Long? = null
)

data class RagChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val citations: List<RagCitation> = emptyList(),
    val backendUsed: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Local-first Multimodal RAG engine ("Ask Your Library") unifying:
 * - Media OCR (`OcrSearchIndex` + `OcrResultStore`)
 * - Video/Audio Speech Transcripts (`TranscriptStore`)
 * - Local Documents (`DocumentIndexStore`: PDF/DOCX/EPUB/Markdown/Code)
 * - User Notes (`MediaNoteStore`), AI Descriptions (`AiMetadataStore`), & Faces (`FaceClusterStore`)
 *
 * Synthesizes answers via:
 * 1. User's configured `CustomAiClient` (if enabled & non-on-device)
 * 2. Local on-device `LlamaCppBridge.generateText(...)` (if a GGUF model is installed)
 * 3. Instant offline extractive synthesis with grounded citations (zero-dependency fallback)
 */
object LibraryRagEngine {

    suspend fun answerQuestion(
        context: Context,
        question: String,
        scopeMedia: List<MediaItem>,
        history: List<RagChatMessage> = emptyList()
    ): RagChatMessage = withContext(Dispatchers.IO) {
        val trimmed = question.trim()
        val mediaByUri = scopeMedia.associateBy { it.uri }
        val citations = retrieveGroundedEvidence(context, trimmed, scopeMedia, mediaByUri)

        if (citations.isEmpty()) {
            return@withContext RagChatMessage(
                id = "a_${System.currentTimeMillis()}",
                isUser = false,
                text = "I couldn't find matching photos, transcripts, notes, or indexed documents for \"$trimmed\". Try running OCR, Document, or Transcript indexing first, or broaden your keywords.",
                citations = emptyList(),
                backendUsed = "Offline Retrieval"
            )
        }

        val retrievedDocs = citations.map { c ->
            (c.mediaItem?.uri ?: c.documentPath ?: c.id) to "[${c.sourceKind}: ${c.title}] ${c.snippet}"
        }

        // 1. Try configured CustomAiClient (Ollama / OpenAI-compatible / Gemini endpoint)
        val aiConfig = runCatching {
            PreferencesRepository.getInstance(context).aiConfig.first()
        }.getOrNull()

        if (aiConfig != null && aiConfig.enabled &&
            !com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer.isOnDeviceEndpoint(aiConfig.normalizedBaseUrl)
        ) {
            val remoteResult = runCatching {
                CustomAiClient().answerFromMediaKnowledge(
                    query = buildHistoryAwarePrompt(trimmed, history),
                    retrievedDocuments = retrievedDocs,
                    config = aiConfig,
                    totalMatchingCount = citations.size
                ).getOrNull()
            }.getOrNull()

            if (remoteResult != null && remoteResult.answer.isNotBlank()) {
                return@withContext RagChatMessage(
                    id = "a_${System.currentTimeMillis()}",
                    isUser = false,
                    text = remoteResult.answer.trim(),
                    citations = citations.take(8),
                    backendUsed = "AI Endpoint (${aiConfig.modelId.ifBlank { "Custom" }})"
                )
            }
        }

        // 2. Try local on-device llama.cpp GGUF model if installed
        val selectedModel = DeepReadModelManager.getSelectedModel(context)
        val ggufFile = DeepReadModelManager.ggufFile(context, selectedModel)
        if (LlamaCppBridge.isAvailable() && DeepReadModelManager.isValidGgufFile(ggufFile)) {
            val localPrompt = buildLocalSynthesisPrompt(trimmed, citations.take(6), history)
            val localAnswer = runCatching {
                LlamaCppBridge.generateText(
                    modelPath = ggufFile.absolutePath,
                    prompt = localPrompt,
                    maxTokens = 384,
                    threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                )
            }.getOrNull()?.trim()
            if (!localAnswer.isNullOrBlank()) {
                return@withContext RagChatMessage(
                    id = "a_${System.currentTimeMillis()}",
                    isUser = false,
                    text = localAnswer,
                    citations = citations.take(8),
                    backendUsed = "Local llama.cpp (${selectedModel.shortName})"
                )
            }
        }

        // 3. Offline grounded extractive synthesis (always works, instant, 100% local)
        val synthesized = buildExtractiveSynthesis(trimmed, citations)
        RagChatMessage(
            id = "a_${System.currentTimeMillis()}",
            isUser = false,
            text = synthesized,
            citations = citations.take(10),
            backendUsed = "Offline Grounded Synthesis"
        )
    }

    private fun retrieveGroundedEvidence(
        context: Context,
        query: String,
        scopeMedia: List<MediaItem>,
        mediaByUri: Map<String, MediaItem>
    ): List<RagCitation> {
        val results = mutableListOf<RagCitation>()
        val seenKeys = HashSet<String>()
        val dateFmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())

        // A. Transcripts (spoken audio in videos)
        val transcriptHits = runCatching {
            TranscriptStore.getInstance(context).searchHits(query, limit = 8)
        }.getOrDefault(emptyList())
        for (hit in transcriptHits) {
            val item = mediaByUri[hit.mediaUri] ?: continue
            if (!seenKeys.add("tr:${item.uri}")) continue
            results.add(
                RagCitation(
                    id = "tr_${item.id}",
                    title = item.name,
                    snippet = hit.snippet,
                    sourceKind = "Transcript",
                    mediaItem = item,
                    timestampMs = hit.matchedSegmentStartMs
                )
            )
        }

        // B. Local Documents (PDF, DOCX, EPUB, MD, Code)
        val docHits = runCatching {
            DocumentIndexStore.getInstance(context).search(query, limit = 8)
        }.getOrDefault(emptyList())
        for (hit in docHits) {
            if (!seenKeys.add("doc:${hit.path}")) continue
            results.add(
                RagCitation(
                    id = "doc_${hit.path.hashCode()}",
                    title = hit.name,
                    snippet = hit.snippet,
                    sourceKind = "Document (${hit.extension.uppercase(Locale.ROOT)})",
                    documentPath = hit.path
                )
            )
        }

        // C. OCR Text Index
        val ocrUris = runCatching {
            OcrSearchIndex.get(context).searchUris(query, limit = 10)
        }.getOrDefault(emptySet())
        val ocrStore = OcrResultStore.get(context)
        for (uri in ocrUris) {
            val item = mediaByUri[uri] ?: continue
            if (!seenKeys.add("ocr:$uri")) continue
            val ocrText = runCatching {
                ocrStore.readForMedia(uri).joinToString(" ") { it.text }.trim()
            }.getOrDefault("")
            val snippet = extractMatchingSnippet(ocrText, query).ifBlank {
                "Captured ${dateFmt.format(Date(item.dateTakenMillis.takeIf { it > 0 } ?: (item.dateAddedSeconds * 1000L)))}"
            }
            results.add(
                RagCitation(
                    id = "ocr_${item.id}",
                    title = item.name,
                    snippet = snippet,
                    sourceKind = "OCR",
                    mediaItem = item
                )
            )
        }

        // D. User Notes
        val noteUris = runCatching {
            MediaNoteStore.getInstance(context).searchUris(query)
        }.getOrDefault(emptySet())
        val noteStore = MediaNoteStore.getInstance(context)
        for (uri in noteUris.take(6)) {
            val item = mediaByUri[uri] ?: continue
            if (!seenKeys.add("note:$uri")) continue
            val noteText = runCatching { noteStore.getNote(uri) }.getOrDefault("")
            results.add(
                RagCitation(
                    id = "note_${item.id}",
                    title = item.name,
                    snippet = noteText.take(200),
                    sourceKind = "Note",
                    mediaItem = item
                )
            )
        }

        // E. AI Descriptions / Knowledge Store
        val aiMatches = runCatching {
            AiMetadataStore(context).searchCompleted(query, limit = 8)
        }.getOrDefault(emptyMap())
        for ((uri, analysis) in aiMatches) {
            val item = mediaByUri[uri] ?: continue
            if (!seenKeys.add("ai:$uri")) continue
            val desc = analysis.description.ifBlank { analysis.tags.joinToString(", ") }
            results.add(
                RagCitation(
                    id = "ai_${item.id}",
                    title = item.name,
                    snippet = desc.take(220),
                    sourceKind = "AI Vision",
                    mediaItem = item
                )
            )
        }

        // F. People / Filename / Folder / Knowledge document text fallback
        val lowerTerms = query.lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }
        if (results.size < 6 && lowerTerms.isNotEmpty()) {
            val knowledgeStore = MediaKnowledgeStore.getInstance(context)
            val faceStore = FaceClusterStore(context)
            val people = runCatching { faceStore.loadVisiblePeopleCached(com.amresalehin.emregallery.face.BuffaloLFaceEngine.ENGINE_ID) }
                .getOrDefault(emptyList())
            val matchingPeople = people.filter { p ->
                val n = p.displayName.lowercase(Locale.ROOT)
                n.isNotBlank() && lowerTerms.any { n.contains(it) }
            }
            if (matchingPeople.isNotEmpty()) {
                val personIndex = runCatching {
                    faceStore.personMediaIndex(
                        com.amresalehin.emregallery.face.BuffaloLFaceEngine.ENGINE_ID,
                        scopeMedia.map { it.uri }
                    )
                }.getOrDefault(emptyMap())
                for (person in matchingPeople.take(2)) {
                    val urisForPerson = personIndex[person.id]?.mediaUris.orEmpty().take(4)
                    for (uri in urisForPerson) {
                        val item = mediaByUri[uri] ?: continue
                        if (!seenKeys.add("person:$uri")) continue
                        val kDoc = runCatching { knowledgeStore.getDocumentText(uri) }.getOrNull()
                        results.add(
                            RagCitation(
                                id = "person_${item.id}",
                                title = item.name,
                                snippet = kDoc?.take(180) ?: "Features ${person.displayName} (${dateFmt.format(Date(item.dateTakenMillis.takeIf { it > 0 } ?: (item.dateAddedSeconds * 1000L)))})",
                                sourceKind = "Person: ${person.displayName}",
                                mediaItem = item
                            )
                        )
                    }
                }
            }
            for (item in scopeMedia) {
                if (results.size >= 10) break
                val hay = "${item.name} ${item.relativePath}".lowercase(Locale.ROOT)
                if (lowerTerms.all { hay.contains(it) } && seenKeys.add("file:${item.uri}")) {
                    results.add(
                        RagCitation(
                            id = "file_${item.id}",
                            title = item.name,
                            snippet = "Folder: ${item.relativePath.ifBlank { "Root" }} · ${dateFmt.format(Date(item.dateTakenMillis.takeIf { it > 0 } ?: (item.dateAddedSeconds * 1000L)))}",
                            sourceKind = if (item.isVideo) "Video" else "Photo",
                            mediaItem = item
                        )
                    )
                }
            }
        }
        return results
    }

    private fun extractMatchingSnippet(fullText: String, query: String): String {
        if (fullText.isBlank()) return ""
        val terms = query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.length >= 2 }
        val lower = fullText.lowercase(Locale.ROOT)
        val idx = terms.mapNotNull { t -> lower.indexOf(t).takeIf { it >= 0 } }.minOrNull() ?: 0
        val start = (idx - 40).coerceAtLeast(0)
        val end = (start + 200).coerceAtMost(fullText.length)
        return fullText.substring(start, end).replace(Regex("\\s+"), " ").trim()
    }

    private fun buildHistoryAwarePrompt(question: String, history: List<RagChatMessage>): String {
        val recent = history.takeLast(4)
        if (recent.isEmpty()) return question
        return buildString {
            append("Conversation context:\n")
            for (msg in recent) {
                append(if (msg.isUser) "User: " else "Assistant: ")
                append(msg.text.take(240)).append('\n')
            }
            append("Current question: ").append(question)
        }
    }

    private fun buildLocalSynthesisPrompt(
        question: String,
        citations: List<RagCitation>,
        history: List<RagChatMessage>
    ): String = buildString {
        append("You are an offline personal library assistant. Answer the user's question concisely using ONLY the retrieved evidence below. Cite item names naturally.\n\n")
        if (history.isNotEmpty()) {
            append("Recent turns:\n")
            history.takeLast(2).forEach {
                append(if (it.isUser) "Q: " else "A: ").append(it.text.take(180)).append('\n')
            }
            append('\n')
        }
        append("Evidence:\n")
        citations.forEachIndexed { i, c ->
            append("${i + 1}. [${c.sourceKind}] ${c.title}: ${c.snippet.take(260)}\n")
        }
        append("\nQuestion: ").append(question).append("\nAnswer:")
    }

    private fun buildExtractiveSynthesis(question: String, citations: List<RagCitation>): String {
        val grouped = citations.groupBy { it.sourceKind }
        val summaryHeader = "Found ${citations.size} relevant match${if (citations.size == 1) "" else "es"} across ${grouped.keys.joinToString(", ")}:"
        return buildString {
            append(summaryHeader).append("\n\n")
            citations.take(6).forEachIndexed { idx, c ->
                val ts = c.timestampMs?.let { " @ ${com.amresalehin.emregallery.asr.MediaTranscript.formatTimestampShort(it)}" } ?: ""
                append("${idx + 1}. **${c.title}** (${c.sourceKind}$ts)\n")
                append("   ${c.snippet.take(180)}\n")
            }
            append("\nTap any citation chip below to open the source directly.")
        }.trim()
    }
}
