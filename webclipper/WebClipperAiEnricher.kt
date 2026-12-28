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
import java.util.Locale
import com.amresalehin.emregallery.pkm.vault.AskLlmEngineMode
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.vault.VaultGroundedQaEngine

internal object WebClipperAiEnricher : WebClipperAiEnrichmentContract {

    /**
     * Single source of truth for whether a bookmark has been AI-enriched.
     * Never treats scraped HTML `<meta description>` or placeholder summaries as AI-enriched.
     */
    override fun isClipAiEnriched(clip: WebClipRecord): Boolean =
        clip.aiEnriched || clip.aiTags.isNotEmpty()

    /**
     * Only bookmarks that have finished initial fetching are eligible for AI enrichment.
     */
    override fun isClipEligibleForAiEnrichment(clip: WebClipRecord): Boolean =
        !clip.clipStatus.equals("pending", ignoreCase = true)

    /**
     * Single source of truth for whether Bookmarks AI enrichment can run, matching
     * [generateAiEnrichmentDetailed]: either a valid configured non-vision LLM provider
     * for [AiFeatureSlot.BOOKMARKS] or an installed local GGUF text model.
     */
    override suspend fun isAiEnrichmentReady(context: Context): Boolean {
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
    override suspend fun clearAiEnrichment(context: Context): Int = withContext(Dispatchers.IO) {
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

    override suspend fun enrichClipWithAiDetailed(context: Context, clip: WebClipRecord): WebClipperEngine.AiEnrichmentOutcome = withContext(Dispatchers.IO) {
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
        val rawExcerpt = WebClipperAiPromptParser.prepareAiExcerpt(
            bodyMarkdown,
            maxChars = bookmarkSettings.aiEnrichmentMaxExcerptChars
        )
        val excerpt = if (rawExcerpt.length >= 20) rawExcerpt else title.trim()
        if (excerpt.length < 10) {
            return null to "Bookmark content is too short to enrich"
        }

        val existingTags = if (bookmarkSettings.aiEnrichmentIncludeExistingTags) {
            runCatching { WebClipperAiPromptParser.collectExistingTagVocabulary(context, limit = 40) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val effectiveSystemPrompt = bookmarkSettings.aiEnrichmentSystemPrompt.trim()
        val prompt = if (bookmarkSettings.aiEnrichmentFinalPromptOverride.isNotBlank()) {
            WebClipperAiPromptParser.resolveBookmarkFinalPrompt(
                override = bookmarkSettings.aiEnrichmentFinalPromptOverride,
                title = title,
                excerpt = excerpt,
                existingTags = existingTags
            )
        } else {
            WebClipperAiPromptParser.buildAiEnrichmentPrompt(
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
                    val parsed = WebClipperAiPromptParser.parseAiEnrichmentJson(raw, maxTags = bookmarkSettings.aiEnrichmentMaxTags)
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
            val parsed = WebClipperAiPromptParser.parseAiEnrichmentJson(answer.answerText, maxTags = bookmarkSettings.aiEnrichmentMaxTags)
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
