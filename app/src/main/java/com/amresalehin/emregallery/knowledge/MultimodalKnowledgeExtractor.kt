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
 * 3. Clean metadata & OCR-summary ingestion (people, places, albums, user tags, and cached OCR)
 *    when AI is unconfigured or unavailable, without noisy regex entity extraction.
 * 4. Programmatic evidence grounding that links extracted quotes back to exact normalized OCR bounding boxes.
 */
object MultimodalKnowledgeExtractor {

    const val VERSION_MULTIMODAL = "multimodal_v2"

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

    private val NON_PLURAL_S_WORDS = setOf(
        "news", "lens", "series", "species", "means", "corps", "headquarters",
        "business", "diabetes", "measles", "rabies", "mumps", "rickets", "shingles",
        "physics", "politics", "economics", "mathematics", "statistics", "ethics",
        "genetics", "linguistics", "athletics", "aerobics", "gymnastics", "dynamics",
        "paris", "thomas", "charles", "james", "chris", "lucas", "marcus", "elias",
        "texas", "wales", "athens", "naples", "brussels", "marseilles", "maldives",
        "philippines", "bahamas", "netherlands", "andaman", "nicobar", "ganges",
        "himalayas", "andes", "alps", "canvas", "atlas", "status", "campus", "focus",
        "virus", "bonus", "radius", "cactus", "syllabus", "analysis", "diagnosis",
        "prognosis", "thesis", "crisis", "basis", "axis", "oasis", "arthritis",
        "gastritis", "hepatitis", "bronchitis", "dermatitis", "sinusitis", "meningitis"
    )

    /**
     * Generates normalized canonical alias keys for entity resolution (handles punctuation,
     * Dr./Mr. abbreviations, and safe English plural/singular variants for non-proper concepts).
     */
    fun canonicalAliasVariants(rawLabel: String, type: KnowledgeNodeType? = null): Set<String> {
        val base = KnowledgeMemoryDynamics.normalizeCanonicalKey(rawLabel)
        if (base.isBlank()) return emptySet()
        val variants = LinkedHashSet<String>()
        variants.add(base)

        val noPunct = base.replace(Regex("[.'’\"-]"), " ").replace(Regex("\\s+"), " ").trim()
        if (noPunct.isNotBlank()) variants.add(noPunct)

        // Never singularize proper names (people or places like Thomas, Paris, Texas, Wales).
        if (type == KnowledgeNodeType.PERSON || type == KnowledgeNodeType.PLACE) {
            return variants
        }

        // Safe singularization for regular English plural concepts only.
        val lastWord = noPunct.substringAfterLast(' ')
        if (noPunct.length >= 5 && lastWord.length >= 4 && lastWord !in NON_PLURAL_S_WORDS) {
            when {
                lastWord.endsWith("ies") && lastWord.length >= 6 -> {
                    variants.add(noPunct.dropLast(3) + "y")
                }
                (lastWord.endsWith("ches") || lastWord.endsWith("shes") ||
                    lastWord.endsWith("xes") || lastWord.endsWith("zes")) && lastWord.length >= 5 -> {
                    variants.add(noPunct.dropLast(2))
                }
                lastWord.endsWith("s") &&
                    !lastWord.endsWith("ss") &&
                    !lastWord.endsWith("us") &&
                    !lastWord.endsWith("is") &&
                    !lastWord.endsWith("as") &&
                    !lastWord.endsWith("os") &&
                    !lastWord.endsWith("es") &&
                    !lastWord.endsWith("ics") -> {
                    variants.add(noPunct.dropLast(1))
                }
            }
        }
        return variants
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

}
