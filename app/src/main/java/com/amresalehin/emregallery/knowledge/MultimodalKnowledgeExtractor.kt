package com.amresalehin.emregallery.knowledge

import android.content.Context
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.ocr.OcrLanguageResult
import com.amresalehin.emregallery.ocr.OcrResultStatus
import com.amresalehin.emregallery.ocr.OcrTextBox
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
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

    const val VERSION_MULTIMODAL = "multimodal_v2"
    const val VERSION_OFFLINE = "structured_offline_v2"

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
            config = aiConfig
        ).map { rawResponse ->
            verifyQuotesAgainstOcr(parseMultimodalExtractionJson(rawResponse), layoutOcr)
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
        val cleanQuote = quote.trim().lowercase(Locale.ROOT)
        if (cleanQuote.length < 3 || boxes.isEmpty()) return null
        val quoteTokens = cleanQuote
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }
            .toSet()

        val matchedBoxes = ArrayList<OcrTextBox>()
        for (box in boxes) {
            if (!box.isValid) continue
            val boxText = box.text.trim().lowercase(Locale.ROOT)
            if (boxText.length < 2) continue
            if (cleanQuote.contains(boxText) || boxText.contains(cleanQuote)) {
                matchedBoxes.add(box)
                continue
            }
            if (quoteTokens.isNotEmpty()) {
                val boxTokens = boxText.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }
                if (boxTokens.isNotEmpty()) {
                    val hits = boxTokens.count { it in quoteTokens }
                    if (hits.toFloat() / boxTokens.size.toFloat() >= 0.6f) {
                        matchedBoxes.add(box)
                    }
                }
            }
        }
        if (matchedBoxes.isEmpty()) return null

        // Cluster matched boxes by vertical proximity so a recurring word at top & bottom of a page
        // doesn't collapse into a single full-page bounding box.
        data class ScoredBox(val box: OcrTextBox, val centerY: Float, val height: Float, val tokenHits: Int)
        val scoredBoxes = matchedBoxes.map { box ->
            val ys = box.points.map { it.y }
            val minYBox = ys.minOrNull() ?: 0f
            val maxYBox = ys.maxOrNull() ?: 0f
            val h = (maxYBox - minYBox).coerceAtLeast(0.01f)
            val bt = box.text.trim().lowercase(Locale.ROOT)
            val hits = if (quoteTokens.isEmpty()) 1 else {
                bt.split(Regex("[^\\p{L}\\p{N}]+")).count { it in quoteTokens }.coerceAtLeast(1)
            }
            ScoredBox(box, (minYBox + maxYBox) * 0.5f, h, hits)
        }.sortedBy { it.centerY }

        val clusters = ArrayList<MutableList<ScoredBox>>()
        for (sb in scoredBoxes) {
            val cluster = clusters.lastOrNull { grp ->
                val ref = grp.last()
                val tol = maxOf(ref.height, sb.height) * 3.5f
                abs(sb.centerY - ref.centerY) <= tol
            }
            if (cluster != null) cluster.add(sb) else clusters.add(mutableListOf(sb))
        }
        val bestCluster = clusters.maxByOrNull { grp -> grp.sumOf { it.tokenHits } }?.map { it.box } ?: matchedBoxes

        val minX = bestCluster.flatMap { it.points }.minOf { it.x }.coerceIn(0f, 1f)
        val minY = bestCluster.flatMap { it.points }.minOf { it.y }.coerceIn(0f, 1f)
        val maxX = bestCluster.flatMap { it.points }.maxOf { it.x }.coerceIn(0f, 1f)
        val maxY = bestCluster.flatMap { it.points }.maxOf { it.y }.coerceIn(0f, 1f)
        return JSONObject().apply {
            put("x1", String.format(Locale.US, "%.4f", minX).toDouble())
            put("y1", String.format(Locale.US, "%.4f", minY).toDouble())
            put("x2", String.format(Locale.US, "%.4f", maxX).toDouble())
            put("y2", String.format(Locale.US, "%.4f", maxY).toDouble())
        }.toString()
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
            appendLine("Analyze BOTH the image (if attached) AND the layout-preserved OCR text + metadata below.")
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
                    {"subject": "Entity Name", "predicate": "short_relation_verb", "object": "Target entity or value", "claim": "Complete atomic factual statement.", "quote": "Exact short verbatim OCR phrase or visual cue"}
                  ]
                }
                """.trimIndent()
            )
            appendLine("Rules:")
            appendLine("- Extract up to 10 high-signal entities (preserve acronyms like ECG, IAS, MRI, Article 356, dosages, organizations, titles).")
            appendLine("- Extract up to 8 atomic factual claims capturing definitions, key-value facts, dosages, amounts, dates, rules, or relationships.")
            appendLine("- Every entity and claim MUST include a short grounding quote from the OCR text or concise visual cue.")
            appendLine("- Omit generic filler words like Photo, Image, Screenshot, Text, Page.")
        }
    }

    /**
     * Parses a multimodal VLM/LLM extraction JSON response resiliently into a verified
     * [ExtractedKnowledgeBundle].
     */
    fun parseMultimodalExtractionJson(rawText: String): ExtractedKnowledgeBundle {
        val cleaned = rawText
            .replace(Regex("(?s)<think>.*?</think>"), "")
            .trim()
        val jsonObj = extractJsonObjectLenient(cleaned) ?: return ExtractedKnowledgeBundle()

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
            val conf = obj.optDouble("confidence", if (quote.isNotBlank()) 0.86 else 0.74)
                .toFloat()
                .coerceIn(0.45f, 0.98f)

            claims.add(
                ExtractedClaim(
                    subject = subject,
                    predicate = predicate,
                    objectValue = objectVal,
                    claimText = claimText,
                    quote = quote.ifBlank { claimText },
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

            // Key: Value (or compact Key - Value) atomic facts while rejecting prose sentences
            val kvColonRegex = Regex("^([\\p{L}][\\p{L}\\p{N}\\s./()&]{1,32})\\s*:\\s*(.{2,140})$")
            val kvDashRegex = Regex("^([\\p{L}][\\p{L}\\p{N}\\s./()&]{1,26})\\s+[\\-–—]\\s+(.{2,140})$")
            for (line in lines) {
                val m = kvColonRegex.find(line) ?: kvDashRegex.find(line) ?: continue
                val keyPart = m.groupValues[1].trim()
                val valPart = m.groupValues[2].trim()
                val keyWords = keyPart.split(Regex("\\s+")).filter { it.isNotBlank() }
                if (keyWords.isEmpty() || keyWords.size > 4) continue
                if (keyWords.first().lowercase(Locale.ROOT) in PROSE_KEY_LEADERS) continue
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

            // ALL-CAPS multi-word headings (e.g., "SARKARIA COMMISSION", "INDIAN POLITY")
            val allCapsHeadingRegex = Regex("\\b([A-Z]{3,}(?:\\s+[A-Z]{3,}){1,3})\\b")
            allCapsHeadingRegex.findAll(cleanOcr.take(4000)).take(4).forEach { m ->
                val rawHeading = m.groupValues[1].trim()
                val words = rawHeading.split(Regex("\\s+"))
                if (words.none { it in ACRONYM_STOP_WORDS }) {
                    val titled = words.joinToString(" ") { w -> w.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) } }
                    addEntity(titled, extractSurroundingSentence(cleanOcr, m.range.first), 0.77f)
                }
            }

            // Non-cased / non-Latin Unicode terms (e.g., Bengali, Devanagari, CJK study notes)
            val nonLatinRegex = Regex("[\\p{Lo}]{2,}(?:\\s+[\\p{Lo}]{2,})?")
            val nonLatinFreq = LinkedHashMap<String, Int>()
            nonLatinRegex.findAll(cleanOcr.take(4000)).forEach { m ->
                val term = m.value.trim()
                if (term.length in 2..36) {
                    nonLatinFreq[term] = (nonLatinFreq[term] ?: 0) + 1
                }
            }
            nonLatinFreq.entries
                .filter { it.value >= 2 || nonLatinFreq.size <= 8 }
                .sortedByDescending { it.value }
                .take(5)
                .forEach { (term, _) ->
                    val idx = cleanOcr.indexOf(term)
                    addEntity(term, if (idx >= 0) extractSurroundingSentence(cleanOcr, idx) else term, 0.76f)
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

    /**
     * Verifies multimodal VLM quotes against layout-preserved OCR when OCR text is present.
     * Quotes that match OCR tokens keep high confidence; unverified quotes (visual-only cues
     * or potential hallucinations) are capped so OCR-verified facts rank higher.
     */
    internal fun verifyQuotesAgainstOcr(
        bundle: ExtractedKnowledgeBundle,
        layoutOcrText: String
    ): ExtractedKnowledgeBundle {
        val cleanOcr = layoutOcrText.trim().lowercase(Locale.ROOT)
        if (cleanOcr.length < 12 || bundle.isEmpty) return bundle
        val ocrTokens = cleanOcr.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }.toHashSet()
        if (ocrTokens.isEmpty()) return bundle

        fun isQuoteGroundedInOcr(quote: String): Boolean {
            val q = quote.trim().lowercase(Locale.ROOT)
            if (q.length < 3) return false
            if (cleanOcr.contains(q)) return true
            val qTokens = q.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 2 }
            if (qTokens.isEmpty()) return false
            val hits = qTokens.count { it in ocrTokens }
            return hits.toFloat() / qTokens.size.toFloat() >= 0.55f
        }

        val verifiedEntities = bundle.entities.map { entity ->
            if (entity.quote.isNotBlank() && !isQuoteGroundedInOcr(entity.quote)) {
                entity.copy(confidence = entity.confidence.coerceAtMost(0.72f))
            } else entity
        }
        val verifiedClaims = bundle.claims.map { claim ->
            if (claim.quote.isNotBlank() && !isQuoteGroundedInOcr(claim.quote)) {
                claim.copy(confidence = claim.confidence.coerceAtMost(0.70f))
            } else claim
        }
        return bundle.copy(entities = verifiedEntities, claims = verifiedClaims)
    }

    private val PROSE_KEY_LEADERS = setOf(
        "the", "a", "an", "this", "that", "these", "those", "in", "on", "at", "by", "for",
        "with", "from", "when", "if", "while", "because", "although", "however", "therefore",
        "it", "he", "she", "they", "we", "you", "there", "here"
    )

    private val ACRONYM_STOP_WORDS = setOf(
        "THE", "AND", "FOR", "NOT", "BUT", "YOU", "ARE", "ALL", "CAN", "HER", "WAS", "ONE",
        "OUR", "OUT", "DAY", "GET", "HAS", "HIM", "HIS", "HOW", "MAN", "NEW", "NOW", "OLD",
        "SEE", "TWO", "WAY", "WHO", "BOY", "DID", "ITS", "LET", "PUT", "SAY", "SHE", "TOO",
        "USE", "IMG", "JPG", "PNG", "PDF", "MP4", "AM", "PM", "OK", "NO", "YES", "OR", "IN",
        "ON", "AT", "TO", "OF", "BY", "AS", "IS", "IT", "BE", "IF", "UP", "SO", "DO", "WE"
    )
}
