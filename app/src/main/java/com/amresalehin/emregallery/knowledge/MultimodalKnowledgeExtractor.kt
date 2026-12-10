package com.amresalehin.emregallery.knowledge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.ocr.OcrLanguageResult
import com.amresalehin.emregallery.ocr.OcrResultStatus
import com.amresalehin.emregallery.ocr.OcrTextBox
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Evidence-grounded multimodal knowledge extractor.
 *
 * Replaces brittle tag-bag / bigram regex extraction with:
 * 1. Layout-preserved OCR reconstruction (grouping [OcrTextBox] polygons into spatial reading lines).
 * 2. Joint multimodal VLM/LLM extraction (sending image + structured OCR + metadata together)
 *    yielding typed entities, aliases, and atomic subject-predicate-object claims with verbatim quotes.
 * 3. High-signal structured offline extraction (key-value facts, acronyms, multi-word entities,
 *    dates/amounts/dosages) when AI is unconfigured or unavailable.
 * 4. Programmatic evidence grounding that links extracted quotes back to exact normalized OCR bounding boxes.
 */
object MultimodalKnowledgeExtractor {

    const val VERSION_MULTIMODAL = "multimodal_v3"
    const val VERSION_OFFLINE = "structured_offline_v3"

    /**
     * Runs full multimodal extraction for a media item using the configured AI provider
     * (either on-device GGUF VLM or remote/local OpenAI/Gemini/Anthropic endpoint).
     */
    suspend fun extractWithMultimodalAi(
        context: Context,
        item: MediaItem,
        aiConfig: AiConfig,
        ocrResults: List<OcrLanguageResult> = emptyList(),
        placeName: String? = null,
        peopleNames: Collection<String> = emptyList(),
        albumNames: Collection<String> = emptyList(),
        customTags: Collection<String> = emptyList(),
        aiAnalysis: AiMediaAnalysis? = null,
        client: CustomAiClient = CustomAiClient()
    ): Result<ExtractedKnowledgeBundle> {
        val layoutOcr = formatLayoutPreservedOcr(ocrResults)
        val videoFrameSheet = if (item.isVideo) buildVideoFrameContactSheetBase64(context, item) else null
        if (item.isVideo && videoFrameSheet.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Could not sample readable video frames for knowledge extraction."))
        }
        val prompt = buildMultimodalExtractionPrompt(
            item = item,
            layoutOcrText = layoutOcr,
            placeName = placeName,
            peopleNames = peopleNames,
            albumNames = albumNames,
            customTags = customTags,
            aiAnalysis = aiAnalysis
        )
        return client.extractMultimodalKnowledge(
            context = context,
            mediaUri = item.uri,
            isVideo = item.isVideo,
            prompt = prompt,
            config = aiConfig,
            jpegBase64Override = videoFrameSheet
        ).map { rawResponse ->
            parseMultimodalExtractionJson(rawResponse, sourceOcrText = layoutOcr)
                .copy(extractorId = aiConfig.modelId.trim())
        }
    }

    /**
     * Samples four chronological frames and renders a bounded contact sheet for image-capable
     * providers. Sampling is capped at 384x216 per tile to control peak memory on Android.
     */
    private fun buildVideoFrameContactSheetBase64(context: Context, item: MediaItem): String? {
        val retriever = MediaMetadataRetriever()
        val sampledFrames = ArrayList<Pair<Long, Bitmap>>(4)
        var sheet: Bitmap? = null
        return try {
            retriever.setDataSource(context, Uri.parse(item.uri))
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(1L)
            val sampleTimes = if (durationMs != null) {
                listOf(0.08, 0.35, 0.65, 0.92)
                    .map { (durationMs * it).toLong().coerceIn(0L, durationMs) }.distinct()
            } else listOf(0L)

            val cellWidth = 384
            val cellHeight = 216
            for (timeMs in sampleTimes) {
                val decodedFrame = runCatching {
                    retriever.getFrameAtTime(timeMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: continue

                // Downscale immediately: keeping four original 4K frames alive can exhaust
                // the memory budget on mid-range devices. Preserve the source aspect ratio.
                val scale = minOf(
                    1f,
                    cellWidth.toFloat() / decodedFrame.width.coerceAtLeast(1),
                    cellHeight.toFloat() / decodedFrame.height.coerceAtLeast(1)
                )
                val targetWidth = (decodedFrame.width * scale).toInt().coerceAtLeast(1)
                val targetHeight = (decodedFrame.height * scale).toInt().coerceAtLeast(1)
                val frame = if (targetWidth == decodedFrame.width && targetHeight == decodedFrame.height) {
                    decodedFrame
                } else {
                    Bitmap.createScaledBitmap(decodedFrame, targetWidth, targetHeight, true).also {
                        runCatching { decodedFrame.recycle() }
                    }
                }
                sampledFrames.add(timeMs to frame)
            }
            if (sampledFrames.isEmpty()) return null

            val columns = 2
            val rows = (sampledFrames.size + columns - 1) / columns
            val contactSheet = Bitmap.createBitmap(columns * cellWidth, rows * cellHeight, Bitmap.Config.ARGB_8888)
            sheet = contactSheet
            val canvas = Canvas(contactSheet)
            canvas.drawColor(Color.BLACK)
            val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val labelBackground = Paint().apply { color = Color.argb(180, 0, 0, 0) }
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 18f
            }

            sampledFrames.forEachIndexed { index, pair ->
                val (timeMs, frame) = pair
                val left = (index % columns) * cellWidth
                val top = (index / columns) * cellHeight
                val frameLeft = left + (cellWidth - frame.width) / 2
                val frameTop = top + (cellHeight - frame.height) / 2
                canvas.drawBitmap(
                    frame,
                    null,
                    Rect(frameLeft, frameTop, frameLeft + frame.width, frameTop + frame.height),
                    imagePaint
                )
                canvas.drawRect(
                    left.toFloat(), (top + cellHeight - 30).toFloat(),
                    (left + cellWidth).toFloat(), (top + cellHeight).toFloat(), labelBackground
                )
                canvas.drawText(
                    String.format(Locale.US, "%.1fs", timeMs / 1_000f),
                    left + 10f, top + cellHeight - 9f, labelPaint
                )
            }

            ByteArrayOutputStream().use { output ->
                if (!contactSheet.compress(Bitmap.CompressFormat.JPEG, 82, output)) return null
                Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
            }
        } catch (_: Exception) {
            null
        } finally {
            sampledFrames.forEach { (_, frame) -> runCatching { frame.recycle() } }
            runCatching { sheet?.recycle() }
            runCatching { retriever.release() }
        }
    }

    /**
     * Reconstructs reading-order lines from spatial [OcrTextBox] polygons when available,
     * preserving headings, tables, and key-value rows instead of flattening OCR into raw words.
     */
    fun formatLayoutPreservedOcr(ocrResults: List<OcrLanguageResult>): String {
        val allBoxes = ocrResults
            .filter { it.status == OcrResultStatus.SUCCESS }
            .flatMap { it.boxes }
            .filter { it.isValid }

        if (allBoxes.isNotEmpty()) {
            data class BoxBounds(val box: OcrTextBox, val minX: Float, val minY: Float, val maxY: Float) {
                val centerY: Float get() = (minY + maxY) * 0.5f
                val height: Float get() = (maxY - minY).coerceAtLeast(0.01f)
            }
            val bounded = allBoxes.map { b ->
                val minX = b.points.minOf { it.x }
                val minY = b.points.minOf { it.y }
                val maxY = b.points.maxOf { it.y }
                BoxBounds(b, minX, minY, maxY)
            }.sortedWith(compareBy<BoxBounds> { it.minY }.thenBy { it.minX })

            val lines = ArrayList<MutableList<BoxBounds>>()
            for (entry in bounded) {
                val matchedLine = lines.lastOrNull { line ->
                    val ref = line.first()
                    val tol = maxOf(ref.height, entry.height) * 0.65f
                    abs(entry.centerY - ref.centerY) <= tol
                }
                if (matchedLine != null) {
                    matchedLine.add(entry)
                } else {
                    lines.add(mutableListOf(entry))
                }
            }
            return lines.joinToString("\n") { line ->
                line.sortedBy { it.minX }.joinToString(" ") { it.box.text.trim() }
            }.trim()
        }

        return ocrResults
            .filter { it.status == OcrResultStatus.SUCCESS && it.text.isNotBlank() }
            .joinToString("\n") { it.text.trim() }
            .trim()
    }

    /**
     * Matches an extracted evidence quote back to normalized `{"x1", "y1", "x2", "y2"}`
     * coordinates from [OcrTextBox] polygons when grounded in OCR text.
     */
    fun findMatchingOcrBboxJson(quote: String, boxes: List<OcrTextBox>): String? {
        val quoteTokens = tokenizeEvidenceText(quote)
        if (quoteTokens.isEmpty() || boxes.isEmpty()) return null

        data class TokenBox(val token: String, val box: OcrTextBox)
        val orderedBoxes = boxes
            .filter { it.isValid }
            .sortedWith(
                compareBy<OcrTextBox> { box -> box.points.minOf { it.y } }
                    .thenBy { box -> box.points.minOf { it.x } }
            )
        val sourceTokens = orderedBoxes.flatMap { box ->
            tokenizeEvidenceText(box.text).map { token -> TokenBox(token, box) }
        }
        if (sourceTokens.size < quoteTokens.size) return null

        // Require the complete quote as an ordered, contiguous token sequence. Partial word
        // overlap can point a claim at unrelated text on the same page, so it is not accepted.
        val matchStart = (0..(sourceTokens.size - quoteTokens.size)).firstOrNull { start ->
            quoteTokens.indices.all { offset ->
                sourceTokens[start + offset].token == quoteTokens[offset]
            }
        } ?: return null

        val matchedBoxes = sourceTokens
            .subList(matchStart, matchStart + quoteTokens.size)
            .map { it.box }
            .distinct()
        if (matchedBoxes.isEmpty()) return null

        val allPoints = matchedBoxes.flatMap { it.points }
            .filter { it.x.isFinite() && it.y.isFinite() }
        if (allPoints.isEmpty()) return null
        val minX = allPoints.minOf { it.x }.coerceIn(0f, 1f)
        val minY = allPoints.minOf { it.y }.coerceIn(0f, 1f)
        val maxX = allPoints.maxOf { it.x }.coerceIn(0f, 1f)
        val maxY = allPoints.maxOf { it.y }.coerceIn(0f, 1f)
        if (maxX <= minX || maxY <= minY) return null

        return JSONObject().apply {
            put("x1", String.format(Locale.US, "%.4f", minX).toDouble())
            put("y1", String.format(Locale.US, "%.4f", minY).toDouble())
            put("x2", String.format(Locale.US, "%.4f", maxX).toDouble())
            put("y2", String.format(Locale.US, "%.4f", maxY).toDouble())
        }.toString()
    }

    /**
     * Verifies an extracted quotation against the source OCR after normalizing only case
     * and whitespace. It deliberately does not accept paraphrases or unordered token overlap.
     */
    fun isQuoteGroundedInText(quote: String, sourceText: String?): Boolean {
        val normalizedQuote = normalizeEvidenceText(quote)
        val normalizedSource = normalizeEvidenceText(sourceText.orEmpty())
        return normalizedQuote.length >= 4 &&
            normalizedSource.isNotEmpty() &&
            normalizedSource.contains(normalizedQuote)
    }

    private fun normalizeEvidenceText(value: String): String =
        value.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[\\s\\u00A0]+"), " ")

    private fun tokenizeEvidenceText(value: String): List<String> =
        normalizeEvidenceText(value)
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotBlank() }

    private fun parseIsoDateMillis(value: String?): Long? {
        val clean = value?.trim().orEmpty()
        if (clean.isBlank() || clean.equals("null", ignoreCase = true)) return null
        return runCatching { Instant.parse(clean).toEpochMilli() }.getOrNull()
            ?: runCatching {
                LocalDate.parse(clean.take(10)).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
            }.getOrNull()
    }

    /**
     * Builds the joint multimodal extraction prompt combining visual inspection with
     * layout-preserved OCR and existing metadata.
     */
    fun buildMultimodalExtractionPrompt(
        item: MediaItem,
        layoutOcrText: String,
        placeName: String? = null,
        peopleNames: Collection<String> = emptyList(),
        albumNames: Collection<String> = emptyList(),
        customTags: Collection<String> = emptyList(),
        aiAnalysis: AiMediaAnalysis? = null
    ): String {
        val ts = if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L
        val dateStr = if (ts > 0L) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts)) else "unknown"
        val cleanPeople = peopleNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanAlbums = albumNames.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val cleanTags = customTags.map { it.trim() }.filter { it.isNotBlank() }.distinct()

        return buildString {
            appendLine("You are an evidence-grounded multimodal personal knowledge extractor.")
            appendLine("Analyze the attached image or video-frame contact sheet together with layout-preserved OCR and metadata.")
            if (item.isVideo) {
                appendLine("Video frames are sampled across the clip and arranged chronologically, left-to-right then top-to-bottom.")
                appendLine("Describe only what these sampled frames support; do not invent unseen motion, dialogue, or events between frames.")
            }
            appendLine("Extract ONLY verifiable, high-signal entities and atomic factual claims grounded directly in what is visible or written. Never invent facts.")
            appendLine()
            appendLine("Context metadata:")
            appendLine("- File: ${item.name} (${if (item.isVideo) "video" else "image"}), Folder: ${item.relativePath.ifBlank { "root" }}, Date: $dateStr")
            if (!placeName.isNullOrBlank()) appendLine("- Place: $placeName")
            if (cleanPeople.isNotEmpty()) appendLine("- Known people: ${cleanPeople.joinToString(", ")}")
            if (cleanAlbums.isNotEmpty()) appendLine("- Albums: ${cleanAlbums.joinToString(", ")}")
            if (cleanTags.isNotEmpty()) appendLine("- User tags: ${cleanTags.joinToString(", ")}")
            if (aiAnalysis != null && aiAnalysis.isCompleted) {
                if (aiAnalysis.title.isNotBlank()) appendLine("- Prior vision title: ${aiAnalysis.title}")
                if (aiAnalysis.description.isNotBlank()) appendLine("- Prior vision description: ${aiAnalysis.description.take(300)}")
            }
            if (layoutOcrText.isNotBlank()) {
                appendLine()
                appendLine("Layout-preserved OCR text:")
                appendLine(layoutOcrText.take(3500))
            }
            appendLine()
            appendLine("Return ONLY valid JSON matching this exact schema (no markdown fences, no commentary):")
            appendLine(
                """
                {
                  "category": "study_note|document|receipt|screenshot|diagram|photo",
                  "summary": "1-2 concise factual sentences synthesizing what this item records.",
                  "entities": [
                    {"name": "Canonical Entity Name", "type": "concept|person|place", "aliases": ["Optional Alias"], "quote": "Exact short verbatim OCR phrase or visual cue"}
                  ],
                  "claims": [
                    {"subject": "Entity Name", "predicate": "short_relation_verb", "object": "Target entity or value", "claim": "Complete atomic factual statement.", "quote": "Exact short verbatim OCR phrase, or a clearly visual cue", "assertion_status": "asserted|negated|uncertain", "valid_from": null, "valid_to": null}
                  ]
                }
                """.trimIndent()
            )
            appendLine("Rules:")
            appendLine("- Extract up to 10 high-signal entities (preserve acronyms like ECG, IAS, MRI, Article 356, dosages, organizations, titles).")
            appendLine("- Extract up to 8 atomic factual claims capturing definitions, key-value facts, dosages, amounts, dates, rules, or relationships.")
            appendLine("- For text evidence, quote one exact contiguous OCR phrase; never paraphrase or manufacture a quotation.")
            appendLine("- A visual observation without an OCR quotation is allowed, but must be identified as a visual cue, not quoted text.")
            appendLine("- Preserve explicit negation and uncertainty in assertion_status. Never convert 'may', 'not', or 'possibly' into an asserted fact.")
            appendLine("- Only provide valid_from / valid_to when a date or interval is explicitly supported; otherwise use null.")
            appendLine("- Omit generic filler words like Photo, Image, Screenshot, Text, Page.")
        }
    }

    /**
     * Parses a multimodal VLM/LLM extraction JSON response resiliently into a verified
     * [ExtractedKnowledgeBundle].
     */
    fun parseMultimodalExtractionJson(
        rawText: String,
        sourceOcrText: String? = null
    ): ExtractedKnowledgeBundle {
        val cleaned = rawText
            .replace(Regex("(?s)<think>.*?</think>"), "")
            .trim()
        val jsonObj = extractJsonObjectLenient(cleaned)
            ?: throw IllegalArgumentException("The multimodal extractor did not return valid JSON.")
        val hasExtractionSchema = jsonObj.has("category") || jsonObj.has("media_category") ||
            jsonObj.has("summary") || jsonObj.has("entities") || jsonObj.has("claims")
        if (!hasExtractionSchema) {
            throw IllegalArgumentException("The multimodal extractor returned JSON without the required extraction schema.")
        }

        val category = jsonObj.optString("category", "")
            .ifBlank { jsonObj.optString("media_category", "photo") }
            .trim()
            .lowercase(Locale.ROOT)
            .ifBlank { "photo" }
        val summary = jsonObj.optString("summary", "").trim().take(500)

        val entities = ArrayList<ExtractedEntity>()
        val seenEntityKeys = HashSet<String>()
        val entitiesArr = jsonObj.optJSONArray("entities") ?: JSONArray()
        for (i in 0 until entitiesArr.length()) {
            val obj = entitiesArr.optJSONObject(i) ?: continue
            val rawName = obj.optString("name", "").ifBlank { obj.optString("label", "") }.trim()
            val cleanName = KnowledgeMemoryDynamics.cleanEntityLabel(rawName) ?: continue
            val rawType = obj.optString("type", "concept").trim().lowercase(Locale.ROOT)
            val nodeType = when (rawType) {
                "person", "people" -> KnowledgeNodeType.PERSON
                "place", "location" -> KnowledgeNodeType.PLACE
                else -> KnowledgeNodeType.CONCEPT
            }
            val dedupKey = "${nodeType.id}:${KnowledgeMemoryDynamics.normalizeCanonicalKey(cleanName)}"
            if (!seenEntityKeys.add(dedupKey)) continue

            val aliasesArr = obj.optJSONArray("aliases")
            val aliases = buildList {
                if (aliasesArr != null) {
                    for (j in 0 until aliasesArr.length()) {
                        val a = KnowledgeMemoryDynamics.cleanEntityLabel(aliasesArr.optString(j, ""))
                        if (a != null && !a.equals(cleanName, ignoreCase = true)) add(a)
                    }
                }
            }
            val quote = obj.optString("quote", "").trim().take(220)
            val conf = obj.optDouble("confidence", if (quote.isNotBlank()) 0.88 else 0.76)
                .toFloat()
                .coerceIn(0.45f, 0.98f)

            entities.add(
                ExtractedEntity(
                    label = cleanName,
                    type = nodeType,
                    aliases = aliases,
                    summary = obj.optString("summary", "").trim().take(240),
                    quote = quote,
                    confidence = conf
                )
            )
            if (entities.size >= 14) break
        }

        val claims = ArrayList<ExtractedClaim>()
        val seenClaimKeys = HashSet<String>()
        val claimsArr = jsonObj.optJSONArray("claims") ?: JSONArray()
        for (i in 0 until claimsArr.length()) {
            val obj = claimsArr.optJSONObject(i) ?: continue
            val subject = KnowledgeMemoryDynamics.cleanEntityLabel(obj.optString("subject", "")) ?: continue
            val predicate = normalizePredicate(obj.optString("predicate", "related_to"))
            val objectVal = obj.optString("object", "").trim().take(180)
            val claimText = obj.optString("claim", "")
                .ifBlank { obj.optString("claim_text", "") }
                .trim()
                .ifBlank {
                    if (objectVal.isNotBlank()) "$subject ${predicate.replace('_', ' ')} $objectVal" else ""
                }
                .take(320)
            if (claimText.length < 6) continue

            val claimKey = KnowledgeMemoryDynamics.normalizeCanonicalKey(claimText)
            if (!seenClaimKeys.add(claimKey)) continue

            val quote = obj.optString("quote", "").trim().take(240)
            val evidenceStatus = when {
                isQuoteGroundedInText(quote, sourceOcrText) -> EvidenceValidationStatus.VERIFIED_OCR
                quote.isNotBlank() -> EvidenceValidationStatus.UNVERIFIED_VISUAL
                else -> EvidenceValidationStatus.UNVERIFIED
            }
            val assertionStatus = when (obj.optString("assertion_status", "asserted").trim().lowercase(Locale.ROOT)) {
                "negated", "false", "denied" -> "negated"
                "uncertain", "suspected", "possible" -> "uncertain"
                else -> "asserted"
            }
            val conf = obj.optDouble("confidence", if (evidenceStatus == EvidenceValidationStatus.VERIFIED_OCR) 0.86 else 0.60)
                .toFloat()
                .coerceIn(0.10f, 0.95f)

            claims.add(
                ExtractedClaim(
                    subject = subject,
                    predicate = predicate,
                    objectValue = objectVal,
                    claimText = claimText,
                    quote = quote,
                    assertionStatus = assertionStatus,
                    validFromMillis = parseIsoDateMillis(obj.optString("valid_from", "")),
                    validToMillis = parseIsoDateMillis(obj.optString("valid_to", "")),
                    evidenceStatus = evidenceStatus,
                    confidence = conf
                )
            )
            if (claims.size >= 12) break
        }

        return ExtractedKnowledgeBundle(
            mediaCategory = category,
            summary = summary,
            entities = entities,
            claims = claims,
            modality = KnowledgeModality.MULTIMODAL_AI,
            extractorVersion = VERSION_MULTIMODAL
        )
    }

    /**
     * Structured offline extraction used when AI is unconfigured or unavailable.
     * Extracts key-value claims, multi-word entities (2–4 words), uppercase acronyms,
     * and structured tags with verbatim evidence quotes.
     */
    fun extractStructuredOffline(
        ocrText: String?,
        aiTitle: String? = null,
        aiDescription: String? = null,
        aiTags: Collection<String> = emptyList(),
        suggestedCollections: Collection<String> = emptyList(),
        customTags: Collection<String> = emptyList(),
        folderPath: String? = null
    ): ExtractedKnowledgeBundle {
        val entities = ArrayList<ExtractedEntity>()
        val seenEntityKeys = HashSet<String>()
        val claims = ArrayList<ExtractedClaim>()
        val seenClaims = HashSet<String>()

        fun addEntity(raw: String, quote: String, conf: Float) {
            val clean = KnowledgeMemoryDynamics.cleanEntityLabel(raw) ?: return
            val key = KnowledgeMemoryDynamics.normalizeCanonicalKey(clean)
            if (key.length < 2 || !seenEntityKeys.add(key)) return
            entities.add(
                ExtractedEntity(
                    label = clean,
                    type = KnowledgeNodeType.CONCEPT,
                    quote = quote.take(200),
                    confidence = conf
                )
            )
        }

        // 1. Explicit user tags, AI tags, collections, and non-generic folder
        customTags.forEach { addEntity(it, "User tag: $it", 0.92f) }
        aiTags.forEach { addEntity(it, "Vision tag: $it", 0.84f) }
        suggestedCollections.forEach { addEntity(it, "Collection: $it", 0.78f) }
        val leafFolder = folderPath?.trim()?.trim('/')?.substringAfterLast('/')?.trim().orEmpty()
        if (leafFolder.isNotBlank() && !KnowledgeMemoryDynamics.isGenericFolder(leafFolder)) {
            val cleanedFolder = leafFolder.replace('_', ' ').replace('-', ' ')
            addEntity(cleanedFolder, "Folder: $leafFolder", 0.65f)
        }

        val cleanOcr = ocrText?.trim().orEmpty()
        val category = inferOfflineCategory(cleanOcr, aiTitle, aiTags, folderPath)

        // 2. Structured OCR extraction: key-value lines, acronyms, multi-word entities, article/section refs
        if (cleanOcr.length >= 6) {
            val lines = cleanOcr.lines().map { it.trim() }.filter { it.length >= 4 }.take(80)

            // Key: Value or Key - Value atomic facts (receipts, notes, lab reports, definitions)
            val kvRegex = Regex("^([\\p{L}][\\p{L}\\p{N}\\s./()&-]{1,36})\\s*[:\\-–—]\\s*(.{2,140})$")
            for (line in lines) {
                val m = kvRegex.find(line) ?: continue
                val keyPart = m.groupValues[1].trim()
                val valPart = m.groupValues[2].trim()
                val cleanSubj = KnowledgeMemoryDynamics.cleanEntityLabel(keyPart) ?: continue
                if (valPart.length < 2 || valPart.startsWith("http", ignoreCase = true)) continue
                val claimText = "$cleanSubj: $valPart".take(260)
                val normClaim = KnowledgeMemoryDynamics.normalizeCanonicalKey(claimText)
                if (seenClaims.add(normClaim)) {
                    addEntity(cleanSubj, line, 0.80f)
                    claims.add(
                        ExtractedClaim(
                            subject = cleanSubj,
                            predicate = "stated_as",
                            objectValue = valPart.take(140),
                            claimText = claimText,
                            quote = line.take(220),
                            confidence = 0.78f
                        )
                    )
                    if (claims.size >= 8) break
                }
            }

            // Acronyms & domain codes (e.g., ECG, MRI, IAS, DNA, Article 356, Section 144)
            val refRegex = Regex("\\b(Article|Section|Schedule|Amendment|Chapter|Case|Rule)\\s+\\d+[A-Za-z]?\\b", RegexOption.IGNORE_CASE)
            refRegex.findAll(cleanOcr.take(4000)).take(6).forEach { m ->
                val ref = m.value.trim()
                addEntity(ref, extractSurroundingSentence(cleanOcr, m.range.first), 0.84f)
            }

            val acronymRegex = Regex("\\b[A-Z]{2,6}(?:-[A-Z0-9]{1,4})?\\b")
            val acronymCounts = HashMap<String, Int>()
            acronymRegex.findAll(cleanOcr.take(4000)).forEach { m ->
                val tok = m.value
                if (tok !in ACRONYM_STOP_WORDS) {
                    acronymCounts[tok] = (acronymCounts[tok] ?: 0) + 1
                }
            }
            acronymCounts.entries
                .sortedByDescending { it.value }
                .take(4)
                .forEach { (acr, _) ->
                    val idx = cleanOcr.indexOf(acr)
                    addEntity(acr, if (idx >= 0) extractSurroundingSentence(cleanOcr, idx) else acr, 0.76f)
                }

            // Multi-word capitalized entities (2 to 4 words, e.g., "Sarkaria Commission", "Indian Constitutional Law")
            val multiWordRegex = Regex("\\b([\\p{Lu}][\\p{Ll}]{2,}(?:\\s+(?:of|and|for|on)?\\s*[\\p{Lu}][\\p{Ll}]{2,}){1,3})\\b")
            val phraseFreq = LinkedHashMap<String, Pair<String, Int>>()
            multiWordRegex.findAll(cleanOcr.take(4000)).forEach { m ->
                val phrase = m.groupValues[1].replace(Regex("\\s+"), " ").trim()
                val key = KnowledgeMemoryDynamics.normalizeCanonicalKey(phrase)
                val prev = phraseFreq[key]
                phraseFreq[key] = (prev?.first ?: phrase) to ((prev?.second ?: 0) + 1)
            }
            phraseFreq.values
                .sortedByDescending { it.second }
                .take(6)
                .forEach { (phrase, _) ->
                    val idx = cleanOcr.indexOf(phrase, ignoreCase = true)
                    addEntity(phrase, if (idx >= 0) extractSurroundingSentence(cleanOcr, idx) else phrase, 0.78f)
                }
        }

        // 3. Fallback salient terms from AI title/description/OCR so sparse items still get clean concepts
        if (entities.size < 6) {
            KnowledgeMemoryDynamics.extractConcepts(
                aiTitle = aiTitle,
                aiDescription = aiDescription,
                aiTags = emptyList(),
                suggestedCollections = emptyList(),
                customTags = emptyList(),
                ocrText = cleanOcr,
                folderPath = null,
                maxConcepts = (10 - entities.size).coerceAtLeast(0)
            ).forEach { (label, conf) ->
                val quote = aiTitle?.takeIf { it.isNotBlank() }
                    ?: aiDescription?.take(160)
                    ?: cleanOcr.take(160)
                addEntity(label, quote, (conf * 0.92f).coerceIn(0.55f, 0.85f))
            }
        }

        // 4. Add a grounded summary claim from AI description if available and no claims extracted yet
        if (claims.isEmpty() && !aiDescription.isNullOrBlank() && entities.isNotEmpty()) {
            val primarySubject = entities.first().label
            claims.add(
                ExtractedClaim(
                    subject = primarySubject,
                    predicate = "described_as",
                    objectValue = aiDescription.trim().take(180),
                    claimText = aiDescription.trim().take(260),
                    quote = aiDescription.trim().take(220),
                    confidence = 0.72f
                )
            )
        }

        val summary = when {
            !aiDescription.isNullOrBlank() -> aiDescription.trim().take(360)
            cleanOcr.isNotBlank() -> cleanOcr.replace(Regex("\\s+"), " ").take(260)
            else -> ""
        }

        val modality = when {
            cleanOcr.isNotBlank() -> KnowledgeModality.OCR
            !aiDescription.isNullOrBlank() || aiTags.isNotEmpty() -> KnowledgeModality.VISION
            else -> KnowledgeModality.USER_TAG
        }

        return ExtractedKnowledgeBundle(
            mediaCategory = category,
            summary = summary,
            entities = entities.take(14),
            claims = claims.take(10),
            modality = modality,
            extractorVersion = VERSION_OFFLINE
        )
    }

    /**
     * Generates normalized canonical alias keys for entity resolution (handles punctuation,
     * Dr./Mr. abbreviations, and simple English plural/singular variants).
     */
    fun canonicalAliasVariants(rawLabel: String): Set<String> {
        val base = KnowledgeMemoryDynamics.normalizeCanonicalKey(rawLabel)
        if (base.isBlank()) return emptySet()
        val variants = LinkedHashSet<String>()
        variants.add(base)

        val noPunct = base.replace(Regex("[.'’\"-]"), " ").replace(Regex("\\s+"), " ").trim()
        if (noPunct.isNotBlank()) variants.add(noPunct)

        // Simple singularization for multi-char English plurals (e.g. "mountains" -> "mountain")
        if (noPunct.length >= 5 && noPunct.endsWith("s") && !noPunct.endsWith("ss") && !noPunct.endsWith("us") && !noPunct.endsWith("is")) {
            variants.add(noPunct.dropLast(1))
        }
        return variants
    }

    private fun inferOfflineCategory(
        ocrText: String,
        aiTitle: String?,
        aiTags: Collection<String>,
        folderPath: String?
    ): String {
        val lowerFolder = folderPath.orEmpty().lowercase(Locale.ROOT)
        val lowerOcr = ocrText.lowercase(Locale.ROOT)
        val lowerTags = aiTags.joinToString(" ").lowercase(Locale.ROOT) + " " + aiTitle.orEmpty().lowercase(Locale.ROOT)
        return when {
            lowerOcr.contains("total") && (lowerOcr.contains("₹") || lowerOcr.contains("rs.") || lowerOcr.contains("$") || lowerOcr.contains("invoice") || lowerOcr.contains("receipt")) -> "receipt"
            lowerTags.contains("diagram") || lowerTags.contains("chart") || lowerTags.contains("graph") -> "diagram"
            lowerFolder.contains("screenshot") || lowerTags.contains("screenshot") -> "screenshot"
            ocrText.length >= 120 && (lowerTags.contains("note") || lowerTags.contains("study") || lowerOcr.contains("article ") || lowerOcr.contains("chapter ")) -> "study_note"
            ocrText.length >= 120 -> "document"
            else -> "photo"
        }
    }

    private fun extractSurroundingSentence(text: String, index: Int): String {
        val start = (index - 60).coerceAtLeast(0)
        val end = (index + 120).coerceAtMost(text.length)
        return text.substring(start, end).replace(Regex("\\s+"), " ").trim()
    }

    private fun normalizePredicate(raw: String): String =
        raw.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "related_to" }

    private fun extractJsonObjectLenient(rawText: String): JSONObject? {
        if (rawText.isBlank()) return null
        val start = rawText.indexOf('{')
        val end = rawText.lastIndexOf('}')
        if (start >= 0 && end > start) {
            val slice = rawText.substring(start, end + 1)
            runCatching { return JSONObject(slice) }
        }
        // Try stripping markdown code fences
        val unfenced = rawText
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return runCatching { JSONObject(unfenced) }.getOrNull()
    }

    private val ACRONYM_STOP_WORDS = setOf(
        "THE", "AND", "FOR", "NOT", "BUT", "YOU", "ARE", "ALL", "CAN", "HER", "WAS", "ONE",
        "OUR", "OUT", "DAY", "GET", "HAS", "HIM", "HIS", "HOW", "MAN", "NEW", "NOW", "OLD",
        "SEE", "TWO", "WAY", "WHO", "BOY", "DID", "ITS", "LET", "PUT", "SAY", "SHE", "TOO",
        "USE", "IMG", "JPG", "PNG", "PDF", "MP4", "AM", "PM", "OK", "NO", "YES", "OR", "IN",
        "ON", "AT", "TO", "OF", "BY", "AS", "IS", "IT", "BE", "IF", "UP", "SO", "DO", "WE"
    )
}
