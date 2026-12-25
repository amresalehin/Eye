package com.amresalehin.emregallery.intelligence.ocr

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin multilingual OCR fusion and cross-script deduplication engine.
 *
 * Solves two fundamental problems when an image contains text in two or more languages:
 * 1. Different script recognizers (PP-OCRv5 model families, ML Kit script clients, etc.)
 *    each run over the full image and hallucinate gibberish on lines written in scripts
 *    they do not support.
 * 2. Overlapping bounding boxes from multiple recognizers must be resolved per region
 *    using both recognizer confidence and Unicode script coherence, then ordered into a
 *    single reading-order transcript and box overlay.
 */
object OcrMultilingualMerger {

    enum class ScriptFamily {
        LATIN,
        DEVANAGARI,
        BENGALI,
        GURMUKHI,
        GUJARATI,
        ORIYA,
        TAMIL,
        TELUGU,
        KANNADA,
        MALAYALAM,
        SINHALA,
        ARABIC,
        HEBREW,
        CYRILLIC,
        GREEK,
        THAI,
        KHMER,
        CJK,
        JAPANESE,
        HANGUL
    }

    private data class RectBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = (right - left).coerceAtLeast(0f)
        val height: Float get() = (bottom - top).coerceAtLeast(0f)
        val area: Float get() = width * height
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    private data class ScoredBoxCandidate(
        val resultIndex: Int,
        val languageCode: String,
        val box: OcrTextBox,
        val bounds: RectBounds,
        val score: Float
    )

    private data class BoundedBox(
        val box: OcrTextBox,
        val bounds: RectBounds
    )

    /**
     * Maps any supported PP-OCRv5, ML Kit, or Tesseract language code to its primary [ScriptFamily].
     */
    fun expectedScriptFor(languageCode: String): ScriptFamily {
        return when (languageCode.trim().lowercase(Locale.ROOT)) {
            "devanagari", "hi", "hin", "mr", "mar", "ne", "nep", "sa", "san",
            "bh", "mai", "ang", "bho", "mah", "sck", "new", "gom", "bgc" -> ScriptFamily.DEVANAGARI

            "ben", "bn", "asm", "as" -> ScriptFamily.BENGALI
            "pan", "pa" -> ScriptFamily.GURMUKHI
            "guj", "gu" -> ScriptFamily.GUJARATI
            "ori", "or" -> ScriptFamily.ORIYA
            "ta", "tam" -> ScriptFamily.TAMIL
            "te", "tel" -> ScriptFamily.TELUGU
            "kan", "kn" -> ScriptFamily.KANNADA
            "mal", "ml" -> ScriptFamily.MALAYALAM
            "sin", "si" -> ScriptFamily.SINHALA

            "arabic", "ar", "ara", "fa", "fas", "ug", "ur", "urd", "ps", "sd", "bal" -> ScriptFamily.ARABIC
            "heb", "he", "iw" -> ScriptFamily.HEBREW

            "cyrillic", "eslav", "ru", "rus", "be", "uk", "bg", "rs_cyrillic", "mn",
            "ab", "ady", "kbd", "av", "dar", "inh", "ce", "lki", "lez", "tab", "kk",
            "ky", "tg", "mk", "tt", "cv", "ba", "mhr", "mo", "udm", "kv", "os", "bua",
            "xal", "tyv", "sah", "kaa" -> ScriptFamily.CYRILLIC

            "el", "ell", "greek" -> ScriptFamily.GREEK
            "th", "tha", "thai" -> ScriptFamily.THAI
            "khm", "km" -> ScriptFamily.KHMER
            "japanese", "japan", "jpn", "ja" -> ScriptFamily.JAPANESE
            "chinese", "ch", "chinese_cht", "chi_sim", "chi_tra", "zh" -> ScriptFamily.CJK
            "korean", "kor", "ko" -> ScriptFamily.HANGUL

            else -> ScriptFamily.LATIN
        }
    }

    /**
     * Scores a recognized text line for a given [languageCode] and recognizer [confidence].
     *
     * Combines recognizer confidence with character/script coherence so that:
     * - A native script recognizer outputting valid Devanagari/Bengali/Arabic/CJK/etc.
     *   beats a Latin recognizer hallucinating punctuation/ASCII on the same region.
     * - A Latin/English recognizer beats a non-Latin recognizer's embedded-Latin fallback
     *   on pure Latin lines.
     * - Pure punctuation/symbol noise is heavily penalized.
     */
    fun scriptQualityScore(
        text: String,
        languageCode: String,
        confidence: Float
    ): Float {
        if (text.isBlank()) return 0f
        val expected = expectedScriptFor(languageCode)

        var nonSpace = 0
        var lettersOrDigits = 0
        var nativeMatches = 0
        var otherScriptLetters = 0
        var kanaMatches = 0
        var replacementOrControl = 0

        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isWhitespace(cp)) continue
            nonSpace++

            if (cp == 0xFFFD || Character.isISOControl(cp)) {
                replacementOrControl++
                continue
            }

            if (Character.isLetterOrDigit(cp) || isIndicCombiningMark(cp)) {
                lettersOrDigits++
            }

            val isKana = isKana(cp)
            if (isKana) kanaMatches++

            val script = classifyCodePointScript(cp)
            if (script != null) {
                if (scriptMatchesExpected(script, expected)) {
                    nativeMatches++
                } else if (script != ScriptFamily.LATIN) {
                    otherScriptLetters++
                }
            }
        }

        if (nonSpace == 0) return 0f
        if (lettersOrDigits == 0) return 0.12f * (confidence.takeIf { it.isFinite() }?.coerceIn(0.05f, 1f) ?: 0.5f)

        val baseConf = confidence.takeIf { it.isFinite() }?.coerceIn(0.05f, 1f) ?: 0.5f
        val alnumRatio = (lettersOrDigits.toFloat() / nonSpace.toFloat()).coerceIn(0f, 1f)
        var score = baseConf * (0.35f + 0.65f * alnumRatio)

        if (replacementOrControl > 0) {
            score *= 0.5f
        }

        if (expected != ScriptFamily.LATIN) {
            val nativeRatio = (nativeMatches.toFloat() / nonSpace.toFloat()).coerceIn(0f, 1f)
            if (nativeMatches > 0) {
                score += 0.28f * nativeRatio
                if (expected == ScriptFamily.JAPANESE && kanaMatches > 0) {
                    score += 0.10f * (kanaMatches.toFloat() / nonSpace.toFloat()).coerceIn(0f, 1f)
                }
            }
        } else {
            val latinRatio = (nativeMatches.toFloat() / nonSpace.toFloat()).coerceIn(0f, 1f)
            if (nativeMatches > 0 && otherScriptLetters == 0) {
                score += 0.08f * latinRatio
            }
        }

        return score.coerceAtLeast(0f)
    }

    /**
     * Resolves overlapping bounding boxes across multiple [OcrLanguageResult]s from the same
     * image pass (for example, ML Kit running Latin + Devanagari + Chinese).
     *
     * Each spatial region is awarded to its single highest-scoring recognizer by
     * [scriptQualityScore]. Every input result keeps its identity and order so per-language
     * cache coverage in `OcrResultStore` remains intact, while foreign-script gibberish and
     * duplicate boxes are eliminated from losing recognizers.
     */
    fun deduplicateCompetingResults(
        results: List<OcrLanguageResult>,
        iouThreshold: Float = 0.35f
    ): List<OcrLanguageResult> {
        val boxBearingIndices = results.indices.filter { idx ->
            results[idx].status == OcrResultStatus.SUCCESS && results[idx].boxes.isNotEmpty()
        }
        if (boxBearingIndices.size <= 1) return results

        val candidates = ArrayList<ScoredBoxCandidate>()
        for (idx in boxBearingIndices) {
            val res = results[idx]
            for (box in res.boxes) {
                if (!box.isValid) continue
                val bounds = computeBounds(box.points) ?: continue
                val score = scriptQualityScore(box.text, res.languageCode, box.confidence)
                candidates.add(
                    ScoredBoxCandidate(
                        resultIndex = idx,
                        languageCode = res.languageCode,
                        box = box,
                        bounds = bounds,
                        score = score
                    )
                )
            }
        }

        val accepted = selectNonOverlappingCandidates(candidates, iouThreshold)
        val boxesByIndex = HashMap<Int, MutableList<OcrTextBox>>()
        for (winner in accepted) {
            boxesByIndex.getOrPut(winner.resultIndex) { ArrayList() }.add(winner.box)
        }

        return results.mapIndexed { idx, original ->
            if (idx !in boxBearingIndices) {
                original
            } else {
                val keptBoxes = sortBoxesReadingOrder(boxesByIndex[idx].orEmpty())
                val rebuiltText = keptBoxes.joinToString("\n") { it.text }.trim()
                original.copy(
                    status = if (rebuiltText.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
                    text = rebuiltText,
                    boxes = keptBoxes
                )
            }
        }
    }

    /**
     * Merges boxes across multiple [OcrLanguageResult]s into one deduplicated, reading-order
     * list suitable for live text selection overlays and unified multilingual display.
     */
    fun mergeMultilingualBoxes(
        results: List<OcrLanguageResult>,
        iouThreshold: Float = 0.35f
    ): List<OcrTextBox> {
        val withBoxes = results.filter { it.status == OcrResultStatus.SUCCESS && it.boxes.isNotEmpty() }
        if (withBoxes.isEmpty()) return emptyList()
        if (withBoxes.size == 1) return sortBoxesReadingOrder(withBoxes.first().boxes.filter { it.isValid })

        val candidates = ArrayList<ScoredBoxCandidate>()
        withBoxes.forEachIndexed { idx, res ->
            for (box in res.boxes) {
                if (!box.isValid) continue
                val bounds = computeBounds(box.points) ?: continue
                val score = scriptQualityScore(box.text, res.languageCode, box.confidence)
                candidates.add(
                    ScoredBoxCandidate(
                        resultIndex = idx,
                        languageCode = res.languageCode,
                        box = box,
                        bounds = bounds,
                        score = score
                    )
                )
            }
        }

        val accepted = selectNonOverlappingCandidates(candidates, iouThreshold)
        return sortBoxesReadingOrder(accepted.map { it.box })
    }

    /**
     * Produces a single unified [OcrLanguageResult] from one or more active language results.
     *
     * - 0 results -> `null`
     * - 1 result (or only 1 result with text) -> returns that result unchanged
     * - 2+ results with text -> spatially merges their boxes (or deduplicates lines if boxless)
     *   into a single clean, reading-order multilingual transcript.
     */
    fun mergeMultilingualResults(results: List<OcrLanguageResult>): OcrLanguageResult? {
        if (results.isEmpty()) return null
        if (results.size == 1) return results.first()

        val successful = results.filter { it.hasText }
        if (successful.isEmpty()) return results.lastOrNull()
        if (successful.size == 1) return successful.first()

        val hasAnyBoxes = successful.any { it.hasBoxes }
        val mergedBoxes = if (hasAnyBoxes) mergeMultilingualBoxes(successful) else emptyList()
        val mergedText = if (mergedBoxes.isNotEmpty()) {
            mergedBoxes.joinToString("\n") { it.text }.trim()
        } else {
            mergeBoxlessLines(successful)
        }

        val distinctCodes = successful.map { it.languageCode }.distinct()
        val distinctNames = successful.map { it.languageName }.distinct()
        val first = successful.first()
        return OcrLanguageResult(
            languageCode = distinctCodes.joinToString("+"),
            languageName = distinctNames.joinToString(" + "),
            engine = first.engine,
            status = if (mergedText.isBlank()) OcrResultStatus.EMPTY else OcrResultStatus.SUCCESS,
            text = mergedText,
            modelId = first.modelId,
            boxes = mergedBoxes
        )
    }

    /**
     * Partitions boxes from a joint multi-language recognizer pass (such as Tesseract initialized
     * with `"eng+ben"`) back to the best-matching language code in [languageCodes] so that
     * per-language cache entries stay clean and non-duplicated while preserving full selection
     * coverage in `OcrResultStore`.
     */
    fun partitionJointBoxesByLanguage(
        boxes: List<OcrTextBox>,
        languageCodes: List<String>,
        fullTextFallback: String = ""
    ): Map<String, Pair<String, List<OcrTextBox>>> {
        val codes = languageCodes.distinct()
        if (codes.isEmpty()) return emptyMap()
        if (codes.size == 1) {
            val sorted = sortBoxesReadingOrder(boxes.filter { it.isValid })
            val text = if (sorted.isNotEmpty()) {
                sorted.joinToString("\n") { it.text }.trim()
            } else {
                fullTextFallback.trim()
            }
            return mapOf(codes.first() to (text to sorted))
        }

        val validBoxes = sortBoxesReadingOrder(boxes.filter { it.isValid })
        if (validBoxes.isEmpty()) {
            val fallback = fullTextFallback.trim()
            val primaryCode = if (fallback.isNotBlank()) {
                pickBestLanguageForText(fallback, codes)
            } else {
                codes.first()
            }
            return codes.associateWith { code ->
                if (code == primaryCode && fallback.isNotBlank()) {
                    fallback to emptyList()
                } else {
                    "" to emptyList()
                }
            }
        }

        val buckets = LinkedHashMap<String, MutableList<OcrTextBox>>(codes.size)
        for (code in codes) buckets[code] = ArrayList()

        for (box in validBoxes) {
            val targetCode = pickBestLanguageForText(box.text, codes)
            buckets.getValue(targetCode).add(box)
        }

        return codes.associateWith { code ->
            val langBoxes = sortBoxesReadingOrder(buckets.getValue(code))
            val langText = langBoxes.joinToString("\n") { it.text }.trim()
            langText to langBoxes
        }
    }

    internal fun pickBestLanguageForText(text: String, languageCodes: List<String>): String {
        if (languageCodes.size == 1) return languageCodes.first()
        var bestCode = languageCodes.first()
        var bestScore = Float.NEGATIVE_INFINITY
        for (code in languageCodes) {
            val score = scriptQualityScore(text, code, confidence = 1f)
            if (score > bestScore) {
                bestScore = score
                bestCode = code
            }
        }
        return bestCode
    }

    /**
     * Sorts [OcrTextBox]es into reading order (top-to-bottom bands, left-to-right within a band)
     * using a transitive clustering algorithm that is safe against TimSort contract violations.
     */
    fun sortBoxesReadingOrder(boxes: List<OcrTextBox>): List<OcrTextBox> {
        if (boxes.size <= 1) return boxes

        val items = boxes.mapNotNull { box ->
            val bounds = computeBounds(box.points) ?: return@mapNotNull null
            BoundedBox(box, bounds)
        }
        if (items.size <= 1) return boxes

        val sortedByTop = items.sortedWith(compareBy<BoundedBox> { it.bounds.top }.thenBy { it.bounds.left })
        val bands = ArrayList<MutableList<BoundedBox>>()
        var currentBandAnchorY = sortedByTop.first().bounds.centerY
        var currentBandHeight = sortedByTop.first().bounds.height.coerceAtLeast(0.01f)
        var currentBand = mutableListOf(sortedByTop.first())
        bands.add(currentBand)

        for (i in 1 until sortedByTop.size) {
            val item = sortedByTop[i]
            val tolerance = max(currentBandHeight, item.bounds.height) * 0.55f
            if (kotlin.math.abs(item.bounds.centerY - currentBandAnchorY) <= tolerance) {
                currentBand.add(item)
                // Keep running average band height/center stable
                val n = currentBand.size.toFloat()
                currentBandAnchorY = ((currentBandAnchorY * (n - 1f)) + item.bounds.centerY) / n
                currentBandHeight = ((currentBandHeight * (n - 1f)) + item.bounds.height.coerceAtLeast(0.01f)) / n
            } else {
                currentBand = mutableListOf(item)
                bands.add(currentBand)
                currentBandAnchorY = item.bounds.centerY
                currentBandHeight = item.bounds.height.coerceAtLeast(0.01f)
            }
        }

        val ordered = ArrayList<OcrTextBox>(items.size)
        for (band in bands) {
            band.sortWith(compareBy<BoundedBox> { it.bounds.left }.thenBy { it.bounds.top })
            for (item in band) ordered.add(item.box)
        }
        return ordered
    }

    private fun selectNonOverlappingCandidates(
        candidates: List<ScoredBoxCandidate>,
        iouThreshold: Float
    ): List<ScoredBoxCandidate> {
        if (candidates.isEmpty()) return emptyList()
        val ranked = candidates.sortedWith(
            compareByDescending<ScoredBoxCandidate> { it.score }
                .thenByDescending { it.box.confidence }
                .thenByDescending { it.box.text.length }
        )

        val accepted = ArrayList<ScoredBoxCandidate>(ranked.size)
        for (candidate in ranked) {
            val overlapsExisting = accepted.any { existing ->
                boxesOverlap(candidate.bounds, existing.bounds, iouThreshold)
            }
            if (!overlapsExisting) {
                accepted.add(candidate)
            }
        }
        return accepted
    }

    private fun boxesOverlap(a: RectBounds, b: RectBounds, iouThreshold: Float): Boolean {
        val interLeft = max(a.left, b.left)
        val interTop = max(a.top, b.top)
        val interRight = min(a.right, b.right)
        val interBottom = min(a.bottom, b.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return false

        val interArea = (interRight - interLeft) * (interBottom - interTop)
        val minArea = min(a.area, b.area)
        if (minArea <= 1e-7f) return false

        // High containment catches when one script splits a foreign line into smaller sub-boxes
        // inside a wider, cleanly recognized line from the correct script.
        val containment = interArea / minArea
        if (containment >= 0.65f) return true

        val unionArea = a.area + b.area - interArea
        if (unionArea <= 1e-7f) return false
        return (interArea / unionArea) >= iouThreshold
    }

    private fun mergeBoxlessLines(results: List<OcrLanguageResult>): String {
        val seen = LinkedHashSet<String>()
        val lines = ArrayList<String>()
        for (res in results) {
            for (rawLine in res.text.lineSequence()) {
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) continue
                val key = trimmed.lowercase(Locale.ROOT)
                if (seen.add(key)) {
                    lines.add(trimmed)
                }
            }
        }
        return lines.joinToString("\n")
    }

    private fun computeBounds(points: List<OcrPoint>): RectBounds? {
        if (points.size < 3) return null
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (pt in points) {
            if (!pt.x.isFinite() || !pt.y.isFinite()) return null
            if (pt.x < minX) minX = pt.x
            if (pt.y < minY) minY = pt.y
            if (pt.x > maxX) maxX = pt.x
            if (pt.y > maxY) maxY = pt.y
        }
        if (maxX <= minX || maxY <= minY) return null
        return RectBounds(minX, minY, maxX, maxY)
    }

    private fun scriptMatchesExpected(actual: ScriptFamily, expected: ScriptFamily): Boolean {
        if (actual == expected) return true
        if (expected == ScriptFamily.JAPANESE && actual == ScriptFamily.CJK) return true
        if (expected == ScriptFamily.CJK && actual == ScriptFamily.JAPANESE) return true
        return false
    }

    private fun isKana(cp: Int): Boolean =
        cp in 0x3040..0x309F || cp in 0x30A0..0x30FF || cp in 0xFF66..0xFF9F

    private fun isIndicCombiningMark(cp: Int): Boolean =
        cp in 0x0900..0x0D7F && Character.getType(cp).let {
            it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt()
        }

    private fun classifyCodePointScript(cp: Int): ScriptFamily? = when (cp) {
        in 0x0041..0x005A, in 0x0061..0x007A, in 0x00C0..0x024F, in 0x1E00..0x1EFF -> ScriptFamily.LATIN
        in 0x0900..0x097F, in 0xA8E0..0xA8FF -> ScriptFamily.DEVANAGARI
        in 0x0980..0x09FF -> ScriptFamily.BENGALI
        in 0x0A00..0x0A7F -> ScriptFamily.GURMUKHI
        in 0x0A80..0x0AFF -> ScriptFamily.GUJARATI
        in 0x0B00..0x0B7F -> ScriptFamily.ORIYA
        in 0x0B80..0x0BFF -> ScriptFamily.TAMIL
        in 0x0C00..0x0C7F -> ScriptFamily.TELUGU
        in 0x0C80..0x0CFF -> ScriptFamily.KANNADA
        in 0x0D00..0x0D7F -> ScriptFamily.MALAYALAM
        in 0x0D80..0x0DFF -> ScriptFamily.SINHALA
        in 0x0600..0x06FF, in 0x0750..0x077F, in 0x08A0..0x08FF,
        in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> ScriptFamily.ARABIC
        in 0x0590..0x05FF -> ScriptFamily.HEBREW
        in 0x0400..0x04FF, in 0x0500..0x052F -> ScriptFamily.CYRILLIC
        in 0x0370..0x03FF, in 0x1F00..0x1FFF -> ScriptFamily.GREEK
        in 0x0E00..0x0E7F -> ScriptFamily.THAI
        in 0x1780..0x17FF -> ScriptFamily.KHMER
        in 0x3040..0x309F, in 0x30A0..0x30FF, in 0xFF66..0xFF9F -> ScriptFamily.JAPANESE
        in 0x4E00..0x9FFF, in 0x3400..0x4DBF, in 0xF900..0xFAFF -> ScriptFamily.CJK
        in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> ScriptFamily.HANGUL
        else -> null
    }
}
