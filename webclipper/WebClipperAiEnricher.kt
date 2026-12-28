package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import android.util.Log
import com.amresalehin.emregallery.intelligence.ask.AiChatMessage
import com.amresalehin.emregallery.intelligence.ask.CustomAiClient
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import com.amresalehin.emregallery.pkm.vault.AskLlmEngineMode
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.vault.VaultGroundedQaEngine

internal object WebClipperAiEnricher {

    private const val BOOKMARK_ENRICHMENT_SYSTEM_PROMPT = DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT

    internal fun previewAiEnrichmentRequest(
        settings: WebClipperSettings,
        systemPromptOverride: String = settings.aiEnrichmentSystemPrompt,
        userPromptOverride: String = settings.aiEnrichmentPrompt,
        sampleExistingTags: List<String> = listOf("research", "android", "reading-list"),
        finalPromptOverride: String = settings.aiEnrichmentFinalPromptOverride
    ): Pair<String, String> {
        val system = systemPromptOverride.trim()
        val customFinal = finalPromptOverride.trim()
        if (customFinal.isNotEmpty()) {
            return system to customFinal
        }
        val existing = if (settings.aiEnrichmentIncludeExistingTags) sampleExistingTags else emptyList()
        val user = buildAiEnrichmentPrompt(
            title = "<Webpage Title>",
            excerpt = "<Cleaned webpage excerpt up to ${settings.aiEnrichmentMaxExcerptChars} chars>",
            template = userPromptOverride,
            existingTags = existing
        )
        return system to user
    }

    internal fun resolveBookmarkFinalPrompt(
        override: String,
        title: String,
        excerpt: String,
        existingTags: List<String> = emptyList()
    ): String {
        val existingTagsCsv = existingTags.joinToString(", ")
        return override.trim()
            .replace("<Webpage Title>", title)
            .replace("{{title}}", title)
            .replace(Regex("<Cleaned webpage excerpt[^>]*>"), Regex.escapeReplacement(excerpt))
            .replace("{{content}}", excerpt)
            .replace("{{existing_tags}}", existingTagsCsv)
    }

    fun collectExistingTagVocabulary(context: Context, limit: Int = 500): List<String> {
        val counts = HashMap<String, Int>()
        val excluded = setOf("web-clip", "quick-note", "image", "pdf", "ocr")
        for (clip in WebClipperStorageDao.listClips(context)) {
            for (tag in normalizeBookmarkTags(clip.tags)) {
                val clean = tag.lowercase(Locale.ROOT)
                if (clean.isNotEmpty() && clean !in excluded) {
                    counts[clean] = (counts[clean] ?: 0) + 1
                }
            }
        }
        return counts.entries
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }
    }

    internal fun buildAiEnrichmentPrompt(
        title: String,
        excerpt: String,
        template: String = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT,
        existingTags: List<String> = emptyList()
    ): String {
        val existingTagsCsv = existingTags.joinToString(", ")
        val effectiveTemplate = normalizeBookmarkAiEnrichmentPrompt(template)
        return Regex("""\{\{(title|content|existing_tags)\}\}""").replace(effectiveTemplate) { match ->
            when (match.groupValues[1]) {
                "title" -> title
                "content" -> excerpt
                "existing_tags" -> existingTagsCsv
                else -> match.value
            }
        }
    }

    /**
     * Strips markdown image/URL noise and large code blocks so token budget goes to prose,
     * keeping both the opening and conclusion of long articles.
     */
    internal fun prepareAiExcerpt(markdown: String, maxChars: Int = 0): String {
        val cleaned = markdown
            .replace(Regex("""!\[[^\]]*\]\([^)]+\)"""), "")
            .replace(Regex("""```[\s\S]*?```""")) { m ->
                if (m.value.length > 400) "[code snippet]" else m.value
            }
            .replace(Regex("""\[([^\]]+)\]\(https?://[^)]+\)"""), "$1")
            .replace(Regex("""https?://\S+"""), "")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .replace(Regex("""[ \t]{2,}"""), " ")
            .trim()
        if (maxChars <= 0 || cleaned.length <= maxChars) return cleaned
        val headLen = (maxChars * 0.72).toInt().coerceAtLeast(200)
        val tailLen = (maxChars - headLen - 5).coerceAtLeast(100)
        return cleaned.take(headLen).trimEnd() + "\n...\n" + cleaned.takeLast(tailLen).trimStart()
    }

    /**
     * Resilient JSON parser for LLM enrichment output:
     * - Strips <think>...</think> reasoning blocks and markdown fences
     * - Extracts balanced JSON objects even if commentary contains braces
     * - Accepts tags as an array, JSON-encoded array, or delimited string
     */
    internal fun parseAiEnrichmentJson(
        rawOutput: String,
        maxTags: Int = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS
    ): WebClipperEngine.AiClipEnrichment? {
        val withoutClosedThink = rawOutput
            .replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), "")
        val withoutThink = if (withoutClosedThink.contains("<think>", ignoreCase = true) &&
            !withoutClosedThink.contains("</think>", ignoreCase = true)
        ) {
            val afterOpen = withoutClosedThink.substringAfter("<think>")
            val braceIdx = afterOpen.indexOf('{')
            if (braceIdx >= 0) afterOpen.substring(braceIdx) else ""
        } else {
            withoutClosedThink
        }
        val stripped = withoutThink
            .replace(Regex("""```(?:json)?""", RegexOption.IGNORE_CASE), "")
            .replace("```", "")
            .trim()
        if (stripped.isEmpty()) return null

        val json = extractFirstEnrichmentJsonObject(stripped)
        if (json == null) {
            return parseAiEnrichmentFallback(stripped, maxTags)
        }

        val keys = json.keys().asSequence().toList()
        val descriptionKey = keys.firstOrNull { it.equals("description", ignoreCase = true) }
            ?: keys.firstOrNull { it.equals("summary", ignoreCase = true) }
        val aiSummary = descriptionKey
            ?.let { json.optString(it) }
            ?.let(::cleanEnrichmentDescription)

        val rawTags = ArrayList<String>()
        val tagsKey = keys.firstOrNull {
            it.equals("tags", ignoreCase = true) ||
                it.equals("keywords", ignoreCase = true) ||
                it.equals("labels", ignoreCase = true)
        }
        when (val tagsValue = tagsKey?.let { json.opt(it) }) {
            is JSONArray -> {
                for (i in 0 until tagsValue.length()) {
                    val item = tagsValue.optString(i).trim()
                    if (item.isNotBlank() && !item.equals("null", ignoreCase = true)) {
                        appendSplitTagTokens(item, rawTags)
                    }
                }
            }
            is String -> {
                val tagText = tagsValue.trim()
                if (tagText.startsWith("[")) {
                    val embeddedArray = runCatching { JSONArray(tagText) }.getOrNull()
                    if (embeddedArray != null) {
                        for (i in 0 until embeddedArray.length()) {
                            val item = embeddedArray.optString(i).trim()
                            if (item.isNotBlank() && !item.equals("null", ignoreCase = true)) {
                                appendSplitTagTokens(item, rawTags)
                            }
                        }
                    } else {
                        appendSplitTagTokens(tagText.trim('[', ']'), rawTags)
                    }
                } else if (tagText.isNotEmpty()) {
                    appendSplitTagTokens(tagText, rawTags)
                }
            }
        }

        val tags = normalizeBookmarkTags(rawTags)
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.length <= 32 }
            .take(maxTags.coerceIn(1, 200))

        if (aiSummary == null && tags.isEmpty()) return null
        return WebClipperEngine.AiClipEnrichment(summary = aiSummary, tags = tags)
    }

    private fun cleanEnrichmentDescription(raw: String?): String? {
        if (raw == null) return null
        val normalized = raw
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        if (normalized.isEmpty() || normalized.equals("null", ignoreCase = true)) return null
        return normalized
    }

    private fun appendSplitTagTokens(raw: String, out: MutableList<String>) {
        raw.split(Regex("[,;\\n]+"))
            .map { it.trim().trim('"', '\'').trimStart('-', '*', '•').trim() }
            .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            .forEach { out.add(it) }
    }

    private fun repairEnrichmentJson(rawJson: String): String {
        // 1. Escape raw newlines/tabs inside JSON string literals.
        val escapedStrings = buildString(rawJson.length + 16) {
            var inStr = false
            var esc = false
            for (c in rawJson) {
                if (inStr) {
                    if (esc) {
                        append(c)
                        esc = false
                    } else when (c) {
                        '\\' -> {
                            append(c)
                            esc = true
                        }
                        '"' -> {
                            append(c)
                            inStr = false
                        }
                        '\n' -> append("\\n")
                        '\r' -> {}
                        '\t' -> append("\\t")
                        else -> append(c)
                    }
                } else {
                    if (c == '"') inStr = true
                    append(c)
                }
            }
        }
        // 2. Quote unquoted comma-separated tokens inside "tags": [ ... ].
        val tagsArrayRegex = Regex(
            """("(?:tags|keywords|labels)"\s*:\s*\[)([^\]]*)(\])""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val quotedTags = tagsArrayRegex.replace(escapedStrings) { m ->
            val inner = m.groupValues[2].trim()
            if (inner.isEmpty() || inner.startsWith('"')) {
                m.value
            } else {
                val items = inner.split(Regex("[,;\n]+"))
                    .map { it.trim().trim('"', '\'').trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(",") { JSONObject.quote(it) }
                "${m.groupValues[1]}$items${m.groupValues[3]}"
            }
        }
        // 3. Remove trailing commas before closing } or ].
        return quotedTags.replace(Regex(""",\s*([}\]])"""), "$1")
    }

    private fun parseAiEnrichmentFallback(stripped: String, maxTags: Int): WebClipperEngine.AiClipEnrichment? {
        val descMatch = Regex(
            """"(?:description|summary)"\s*:\s*"((?:\\.|[^"\\])*)"""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(stripped) ?: Regex(
            """"(?:description|summary)"\s*:\s*"((?:\\.|[^"\\])*)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(stripped)

        val aiSummary = descMatch?.groupValues?.getOrNull(1)
            ?.replace("\\n", "\n")
            ?.replace("\\\"", "\"")
            ?.replace("\\\\", "\\")
            ?.let(::cleanEnrichmentDescription)

        val rawTags = ArrayList<String>()
        val tagsArrayMatch = Regex(
            """"(?:tags|keywords|labels)"\s*:\s*\[([^\]]*)\]?""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(stripped)
        if (tagsArrayMatch != null) {
            appendSplitTagTokens(tagsArrayMatch.groupValues[1], rawTags)
        } else {
            val tagsStringMatch = Regex(
                """"(?:tags|keywords|labels)"\s*:\s*"([^"]*)"""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            ).find(stripped)
            if (tagsStringMatch != null) {
                appendSplitTagTokens(tagsStringMatch.groupValues[1], rawTags)
            }
        }

        val tags = normalizeBookmarkTags(rawTags)
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.length <= 32 }
            .take(maxTags.coerceIn(1, 200))

        if (aiSummary == null && tags.isEmpty()) return null
        return WebClipperEngine.AiClipEnrichment(summary = aiSummary, tags = tags)
    }

    private fun extractFirstEnrichmentJsonObject(text: String): JSONObject? {
        var idx = 0
        while (idx < text.length) {
            val start = text.indexOf('{', idx)
            if (start < 0) break
            var depth = 0
            var inString = false
            var escaped = false
            var end = -1
            for (i in start until text.length) {
                val c = text[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                end = i
                                break
                            }
                        }
                    }
                }
            }
            if (end > start) {
                val slice = text.substring(start, end + 1)
                val candidate = runCatching { JSONObject(slice) }.getOrNull()
                    ?: runCatching { JSONObject(repairEnrichmentJson(slice)) }.getOrNull()
                if (candidate != null) {
                    fun hasEnrichmentKeys(obj: JSONObject): Boolean =
                        obj.keys().asSequence().any { key ->
                            key.equals("description", ignoreCase = true) ||
                                key.equals("summary", ignoreCase = true) ||
                                key.equals("tags", ignoreCase = true) ||
                                key.equals("keywords", ignoreCase = true) ||
                                key.equals("labels", ignoreCase = true)
                        }
                    if (hasEnrichmentKeys(candidate)) return candidate
                    for (wrapperKey in listOf("result", "data", "response", "output")) {
                        val nested = candidate.optJSONObject(wrapperKey)
                        if (nested != null && hasEnrichmentKeys(nested)) return nested
                    }
                }
                idx = end + 1
            } else {
                idx = start + 1
            }
        }
        return null
    }

    /**
     * Single source of truth for whether a bookmark has been AI-enriched.
     * Never treats scraped HTML `<meta description>` or placeholder summaries as AI-enriched.
     */
    fun isClipAiEnriched(clip: WebClipRecord): Boolean =
        clip.aiEnriched || clip.aiTags.isNotEmpty()

    /**
     * Only bookmarks that have finished initial fetching are eligible for AI enrichment.
     */
    fun isClipEligibleForAiEnrichment(clip: WebClipRecord): Boolean =
        !clip.clipStatus.equals("pending", ignoreCase = true)

    /**
     * Single source of truth for whether Bookmarks AI enrichment can run, matching
     * [generateAiEnrichmentDetailed]: either a valid configured non-vision LLM provider
     * for [AiFeatureSlot.BOOKMARKS] or an installed local GGUF text model.
     */
    suspend fun isAiEnrichmentReady(context: Context): Boolean {
        val appCtx = context.applicationContext
        val providerConfig = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.BOOKMARKS)
        }.getOrNull()
        val remoteOrLocalProviderReady = providerConfig != null &&
            providerConfig.isConfigured &&
            providerConfig.enabled &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(providerConfig.baseUrl) &&
            !(providerConfig.strictLocalOnly && !providerConfig.isLocalEndpoint)
        if (remoteOrLocalProviderReady) return true
        return runCatching {
            VaultGroundedQaEngine.resolveActiveEngineSummary(
                context = appCtx,
                mode = AskLlmEngineMode.LOCAL,
                featureSlot = AiFeatureSlot.BOOKMARKS
            ).hasAnyLlm
        }.getOrDefault(false)
    }

    /**
     * Clears AI enrichment state (`aiEnriched` flag and AI-generated tags) across all saved
     * bookmarks while preserving user-added tags, highlights, notes, and bookmark files.
     */
    suspend fun clearAiEnrichment(context: Context): Int = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val clips = runCatching { WebClipperStorageDao.listClips(appCtx) }.getOrDefault(emptyList())
        var cleared = 0
        for (clip in clips) {
            if (!isClipAiEnriched(clip) || !clip.file.exists()) continue
            val aiTagKeys = clip.aiTags.map { it.trim().lowercase(Locale.ROOT) }.toSet()
            val updated = WebClipperStorageDao.updateClipMetadata(appCtx, clip.file, notifyListeners = false) { meta ->
                val remainingTags = if (aiTagKeys.isEmpty()) {
                    meta.tags
                } else {
                    meta.tags.filterNot { it.trim().lowercase(Locale.ROOT) in aiTagKeys }
                }
                meta.copy(
                    tags = remainingTags,
                    aiTags = emptyList(),
                    aiEnriched = false
                )
            }
            if (updated != null) cleared++
        }
        if (cleared > 0) {
            WebClipperStorageDao.notifyClipsChanged()
        }
        cleared
    }

    suspend fun enrichClipWithAiDetailed(context: Context, clip: WebClipRecord): WebClipperEngine.AiEnrichmentOutcome = withContext(Dispatchers.IO) {
        try {
            if (!clip.file.exists()) return@withContext WebClipperEngine.AiEnrichmentOutcome.Failure("Bookmark file not found")
            val appCtx = context.applicationContext
            val raw = runCatching { clip.file.readText() }.getOrNull()
                ?: return@withContext WebClipperEngine.AiEnrichmentOutcome.Failure("Could not read bookmark file")
            val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, fallbackTitle = clip.title)
            val bodyWithFallback = buildString {
                val cleanBody = parsed.body.trim()
                if (cleanBody.isNotEmpty()) append(cleanBody)
                if (length < 40) {
                    val desc = parsed.metadata.summary?.trim().orEmpty()
                    if (desc.isNotEmpty() && !cleanBody.contains(desc)) {
                        if (isNotEmpty()) append("\n\n")
                        append(desc)
                    }
                }
            }
            if (bodyWithFallback.length < 15 && parsed.metadata.title.trim().length < 10) {
                return@withContext WebClipperEngine.AiEnrichmentOutcome.Failure("Bookmark has too little text to enrich")
            }

            val (enrichment, failureReason) = generateAiEnrichmentDetailed(appCtx, parsed.metadata.title, bodyWithFallback)
            if (enrichment == null) {
                return@withContext WebClipperEngine.AiEnrichmentOutcome.Failure(failureReason ?: "AI enrichment unavailable")
            }
            val mergedTags = mergeBookmarkAiTags(
                existingTags = parsed.metadata.tags,
                existingAiTags = parsed.metadata.aiTags,
                suggestedAiTags = enrichment.tags
            )
            val updatedMeta = parsed.metadata.copy(
                summary = enrichment.summary ?: parsed.metadata.summary,
                category = null,
                tags = mergedTags.first,
                aiTags = mergedTags.second,
                aiEnriched = true
            )
            clip.file.writeText(KnowledgeVaultManager.renderMarkdownWithFrontmatter(updatedMeta, parsed.body))
            UnifiedKnowledgeIndexer.indexSingleFile(appCtx, clip.file, isVaultRoot = true)
            WebClipperStorageDao.invalidateCacheFor(clip.file)
            WebClipperStorageDao.notifyClipsChanged()
            WebClipperEngine.AiEnrichmentOutcome.Success
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("WebClipperEngine", "AI enrichment failed for clip ${clip.id}", t)
            WebClipperEngine.AiEnrichmentOutcome.Failure(t.message?.take(120) ?: "AI enrichment failed")
        }
    }

    internal suspend fun generateAiEnrichment(
        context: Context,
        title: String,
        bodyMarkdown: String
    ): WebClipperEngine.AiClipEnrichment? = generateAiEnrichmentDetailed(context, title, bodyMarkdown).first

    private suspend fun generateAiEnrichmentDetailed(
        context: Context,
        title: String,
        bodyMarkdown: String
    ): Pair<WebClipperEngine.AiClipEnrichment?, String?> {
        val bookmarkSettings = WebClipperSettingsStore.getSettings(context)
        val rawExcerpt = prepareAiExcerpt(
            bodyMarkdown,
            maxChars = bookmarkSettings.aiEnrichmentMaxExcerptChars
        )
        val excerpt = if (rawExcerpt.length >= 20) rawExcerpt else title.trim()
        if (excerpt.length < 10) {
            return null to "Bookmark content is too short to enrich"
        }

        val existingTags = if (bookmarkSettings.aiEnrichmentIncludeExistingTags) {
            runCatching { collectExistingTagVocabulary(context, limit = 40) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val effectiveSystemPrompt = bookmarkSettings.aiEnrichmentSystemPrompt.trim()
        val prompt = if (bookmarkSettings.aiEnrichmentFinalPromptOverride.isNotBlank()) {
            resolveBookmarkFinalPrompt(
                override = bookmarkSettings.aiEnrichmentFinalPromptOverride,
                title = title,
                excerpt = excerpt,
                existingTags = existingTags
            )
        } else {
            buildAiEnrichmentPrompt(
                title = title,
                excerpt = excerpt,
                template = bookmarkSettings.aiEnrichmentPrompt,
                existingTags = existingTags
            )
        }

        // Use the provider selected for the Bookmarks feature directly. This avoids a separate
        // availability pre-check disagreeing with the provider that the request actually uses.
        val providerConfig = runCatching {
            AiPreferencesManager(context.applicationContext).currentConfigFor(AiFeatureSlot.BOOKMARKS)
        }.getOrNull()

        var cloudFailureReason: String? = null
        if (providerConfig == null || !providerConfig.isConfigured) {
            cloudFailureReason = if (providerConfig != null && !providerConfig.enabled) {
                "AI is disabled in AI Settings"
            } else {
                "No configured AI provider for Bookmarks"
            }
        } else if (LocalVlmVisionAnalyzer.isOnDeviceEndpoint(providerConfig.baseUrl)) {
            cloudFailureReason = "Bookmarks is assigned to an on-device vision endpoint"
        } else if (providerConfig.strictLocalOnly && !providerConfig.isLocalEndpoint) {
            cloudFailureReason = "Blocked by Strict Local Only mode"
        } else {
            try {
                val raw = withTimeoutOrNull(bookmarkSettings.aiEnrichmentTimeoutMs) {
                    CustomAiClient.shared.streamChat(
                        config = providerConfig,
                        messages = listOf(AiChatMessage("user", prompt)),
                        systemPrompt = effectiveSystemPrompt.ifBlank { null },
                        temperature = bookmarkSettings.aiEnrichmentTemperature.toDouble(),
                        maxTokens = bookmarkSettings.aiEnrichmentMaxTokens,
                        onDelta = {}
                    ).getOrThrow()
                }
                if (raw == null) {
                    cloudFailureReason = "AI timed out after ${bookmarkSettings.aiEnrichmentTimeoutMs / 1000L}s"
                    Log.w("WebClipperEngine", "Cloud bookmark AI enrichment timed out")
                } else {
                    val parsed = parseAiEnrichmentJson(raw, maxTags = bookmarkSettings.aiEnrichmentMaxTags)
                    if (parsed != null) return parsed to null
                    cloudFailureReason = "AI returned unparseable JSON (try raising Max Tokens)"
                    Log.w("WebClipperEngine", "Bookmark AI provider returned no parseable summary or tags: ${raw.take(200)}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                cloudFailureReason = t.message?.take(120)?.ifBlank { null } ?: "AI provider request failed"
                Log.w("WebClipperEngine", "Cloud bookmark AI enrichment failed; trying local model", t)
            }
        }

        // Fall back to an installed local GGUF model when the assigned cloud provider is absent,
        // invalid, or temporarily unavailable.
        val localSummary = VaultGroundedQaEngine.resolveActiveEngineSummary(
            context = context,
            mode = AskLlmEngineMode.LOCAL,
            featureSlot = AiFeatureSlot.BOOKMARKS
        )
        if (!localSummary.hasAnyLlm) {
            Log.w("WebClipperEngine", "Bookmark AI enrichment unavailable: $cloudFailureReason (no local GGUF model installed)")
            return null to (cloudFailureReason ?: "No configured Bookmarks provider or local model")
        }

        return try {
            val answer = withTimeoutOrNull(bookmarkSettings.aiEnrichmentTimeoutMs) {
                VaultGroundedQaEngine.streamChat(
                    context = context,
                    userMessage = prompt,
                    conversationHistory = emptyList(),
                    useVaultContext = false,
                    engineMode = AskLlmEngineMode.LOCAL,
                    enableAgentTools = false,
                    featureSlot = AiFeatureSlot.BOOKMARKS,
                    onRequestReview = { draft ->
                        draft.copy(
                            systemPrompt = effectiveSystemPrompt,
                            temperature = bookmarkSettings.aiEnrichmentTemperature.toDouble(),
                            maxTokens = bookmarkSettings.aiEnrichmentMaxTokens
                        )
                    },
                    onStatus = {},
                    onDelta = {}
                )
            } ?: run {
                Log.w("WebClipperEngine", "Local bookmark AI enrichment timed out")
                return null to (cloudFailureReason ?: "Local AI timed out")
            }
            if (answer.isExtractiveFallback) {
                Log.w("WebClipperEngine", "Local bookmark AI enrichment unavailable: ${answer.answerText.take(180)}")
                return null to (cloudFailureReason ?: "Local model unavailable")
            }
            val parsed = parseAiEnrichmentJson(answer.answerText, maxTags = bookmarkSettings.aiEnrichmentMaxTags)
            if (parsed == null) {
                Log.w("WebClipperEngine", "Local bookmark model returned no parseable enrichment JSON")
                null to (cloudFailureReason ?: "Local AI returned unparseable JSON")
            } else {
                parsed to null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w("WebClipperEngine", "Local bookmark AI enrichment failed", t)
            null to (cloudFailureReason ?: t.message?.take(120) ?: "Local AI enrichment failed")
        }
    }

}
