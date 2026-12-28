package com.amresalehin.emre.ai.documents

import android.content.Context
import android.graphics.Bitmap
import com.amresalehin.emre.ai.agent.ToolExecutionScope
import com.amresalehin.emre.ai.agent.VaultAgentTool
import com.amresalehin.emre.ai.agent.VaultToolRegistry
import com.amresalehin.emre.ai.chat.EmrePrivacyGuard
import com.amresalehin.emre.ai.chat.EmrePrivacyPolicyMode
import com.amresalehin.emre.ai.chat.EmreSessionCompaction
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.documents.qa.QaCloudExecutionEngine
import com.amresalehin.emre.ai.documents.qa.QaLocalExecutionEngine
import com.amresalehin.emre.ai.documents.qa.QaPassageRetriever
import com.amresalehin.emre.ai.documents.qa.QaPromptBuilder
import com.amresalehin.emre.ai.research.ResearchStore
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.EmreLimitsConfig
import com.amresalehin.emre.core.preferences.EmreLimitsStore
import com.amresalehin.emre.ai.agent.GroundedContextChunk
import com.amresalehin.emre.notes.VaultWorkspace
import com.amresalehin.emre.notes.VaultWorkspaceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Slim multi-turn streaming LLM chat orchestrator with optional Vault RAG grounding.
 *
 * Delegates prompt assembly, retrieval query rewriting, hybrid passage retrieval, cloud ReAct
 * streaming, and on-device GGUF vision/text inference to focused modules under
 * [com.amresalehin.emre.ai.documents.qa] while preserving 100% API compatibility.
 */
object VaultGroundedQaEngine {

    internal const val SOURCE_CONTEXT_MARKER = QaPromptBuilder.SOURCE_CONTEXT_MARKER

    internal fun decodeBase64ImageToBitmap(
        base64Data: String,
        maxDimPx: Int = QaPromptBuilder.MAX_LOCAL_IMAGE_DIM_PX
    ): Bitmap? = QaPromptBuilder.decodeBase64ImageToBitmap(base64Data, maxDimPx)

    internal fun buildSourceContextMessage(
        attachedFilesContext: String,
        vaultContext: String,
        strictQueryMode: Boolean
    ): AiChatMessage? = QaPromptBuilder.buildSourceContextMessage(
        attachedFilesContext = attachedFilesContext,
        vaultContext = vaultContext,
        strictQueryMode = strictQueryMode
    )

    internal fun buildAskEmreSystemPrompt(
        tuning: KnowledgeIndexingConfig,
        taskProfile: AskEmrePromptProfile,
        workspacePrompt: String? = null,
        includeWorkspaceInstructions: Boolean = false,
        includeSourceContextInstructions: Boolean = false,
        strictQueryMode: Boolean = false,
        agentTools: List<VaultAgentTool> = emptyList(),
        ignoreFinalOverride: Boolean = false
    ): String = QaPromptBuilder.buildAskEmreSystemPrompt(
        tuning = tuning,
        taskProfile = taskProfile,
        workspacePrompt = workspacePrompt,
        includeWorkspaceInstructions = includeWorkspaceInstructions,
        includeSourceContextInstructions = includeSourceContextInstructions,
        strictQueryMode = strictQueryMode,
        agentTools = agentTools,
        ignoreFinalOverride = ignoreFinalOverride
    )

    suspend fun resolveActiveEngineSummary(
        context: Context,
        mode: AskLlmEngineMode = AskLlmEngineMode.AUTO,
        featureSlot: AiFeatureSlot = AiFeatureSlot.ASK_EMRE
    ): AskLlmEngineSummary = QaLocalExecutionEngine.resolveActiveEngineSummary(context, mode, featureSlot)

    suspend fun streamChat(
        context: Context,
        userMessage: String,
        conversationHistory: List<Pair<String, String>> = emptyList(),
        workspace: VaultWorkspace? = null,
        useVaultContext: Boolean = true,
        engineMode: AskLlmEngineMode = AskLlmEngineMode.AUTO,
        attachedImages: List<Pair<String, String>> = emptyList(),
        attachedFilesContext: String = "",
        enableAgentTools: Boolean = true,
        featureSlot: AiFeatureSlot = AiFeatureSlot.ASK_EMRE,
        sessionCompaction: EmreSessionCompaction? = null,
        privacyGuard: EmrePrivacyGuard = EmrePrivacyGuard(),
        onRequestReview: suspend (VaultAiRequestDraft) -> VaultAiRequestDraft? = { it },
        onStatus: suspend (String) -> Unit = {},
        onDelta: suspend (String) -> Unit = {}
    ): VaultQaAnswer = withContext(Dispatchers.IO) {
        val cleanQuery = userMessage.trim()
        val appCtx = context.applicationContext
        if (cleanQuery.isEmpty()) {
            return@withContext VaultQaAnswer(
                answerText = "",
                citations = emptyList(),
                engineLabel = "Ask Emre",
                isExtractiveFallback = false
            )
        }

        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val availability = QaLocalExecutionEngine.resolveEngineAvailability(appCtx, featureSlot)
        val remoteConfig = availability.remoteConfig
        val installedModel = availability.installedLocal

        val configuredPrivacyMode = runCatching {
            EmrePrivacyPolicyMode.valueOf(tuning.qaPrivacyPolicyMode)
        }.getOrDefault(EmrePrivacyPolicyMode.BALANCED)
        privacyGuard.updatePolicy(configuredPrivacyMode)
        val privacyPreferLocal = engineMode == AskLlmEngineMode.AUTO &&
            privacyGuard.shouldPreferLocalExecution(cleanQuery, hasLocalModel = installedModel != null)
        val usingCloud = engineMode != AskLlmEngineMode.LOCAL && availability.cloudAvailable && !privacyPreferLocal

        val wsTemperature = (workspace?.temperature ?: tuning.qaTemperature).coerceIn(0f, 1.5f).toDouble()
        val wsSimilarityThreshold = (workspace?.similarityThreshold ?: if (usingCloud) 0.16f else 0.18f)
            .coerceIn(0f, 0.9f)
        val wsHistoryDepth = (workspace?.historyDepth ?: 12).coerceAtLeast(2)
        val wsTopN = workspace?.topN?.coerceAtLeast(1)
        val wsUseReranker = workspace?.usesReranker == true
        val isStrictQueryMode = workspace?.isStrictQueryMode == true
        val wsAttachedDocUris = if (workspace != null) {
            runCatching { VaultWorkspaceStore.getInstance(appCtx).getWorkspaceDocumentUris(workspace.id) }
                .getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val wsDirectlyPinnedDocUris = if (workspace != null) {
            runCatching { VaultWorkspaceStore.getInstance(appCtx).getPinnedDocumentUris(workspace.id) }
                .getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val isScopedWorkspace = workspace != null && !workspace.isDefault &&
            (workspace.pinnedFolders.isNotEmpty() || workspace.pinnedFiles.isNotEmpty() || wsAttachedDocUris.isNotEmpty())

        val effectiveUseVault = useVaultContext || isStrictQueryMode
        val retrieval = if (effectiveUseVault) {
            QaPassageRetriever.retrieveGroundedContext(
                appCtx = appCtx,
                cleanQuery = cleanQuery,
                conversationHistory = conversationHistory,
                workspace = workspace,
                wsAttachedDocUris = wsAttachedDocUris,
                wsDirectlyPinnedDocUris = wsDirectlyPinnedDocUris,
                isScopedWorkspace = isScopedWorkspace,
                wsTopN = wsTopN,
                wsSimilarityThreshold = wsSimilarityThreshold,
                wsUseReranker = wsUseReranker,
                tuning = tuning,
                remoteConfig = remoteConfig,
                usingCloud = usingCloud,
                onRequestReview = onRequestReview,
                onStatus = onStatus
            )
        } else {
            null
        }
        val citations = retrieval?.citations.orEmpty()
        val contextBlock = retrieval?.contextBlock.orEmpty()

        if (isStrictQueryMode && citations.isEmpty() && attachedFilesContext.isBlank() && attachedImages.isEmpty()) {
            val refusal = workspace?.effectiveQueryRefusalResponse ?: VaultWorkspace.DEFAULT_QUERY_REFUSAL_RESPONSE
            onDelta(refusal)
            val refusalEngineLabel = if (usingCloud) {
                remoteConfig?.modelId?.trim()?.ifBlank { "Cloud LLM" } ?: "Cloud LLM"
            } else {
                installedModel?.first?.shortName ?: "Ask Emre"
            }
            return@withContext VaultQaAnswer(
                answerText = refusal,
                citations = emptyList(),
                engineLabel = refusalEngineLabel,
                isExtractiveFallback = false
            )
        }

        val selectedTaskProfile = QaPromptBuilder.resolveTaskPromptProfile(
            query = cleanQuery,
            hasAttachments = attachedFilesContext.isNotBlank() || attachedImages.isNotEmpty(),
            vaultGroundingEnabled = effectiveUseVault,
            strictQueryMode = isStrictQueryMode,
            agentToolsEnabled = enableAgentTools && usingCloud && !isStrictQueryMode
        )
        val workspacePrompt = workspace?.systemPrompt?.trim()?.takeIf { it.isNotEmpty() }
        val sourceContextMessage = buildSourceContextMessage(
            attachedFilesContext = attachedFilesContext,
            vaultContext = contextBlock,
            strictQueryMode = isStrictQueryMode
        )
        val includeSourceContextInstructions = sourceContextMessage != null || attachedImages.isNotEmpty()
        val activeTools = if (enableAgentTools && usingCloud && !isStrictQueryMode) {
            VaultToolRegistry.defaultTools()
        } else {
            emptyList()
        }
        val memoriesSnippet = runCatching {
            ResearchStore.getInstance(appCtx).formatMemoriesForPrompt(cleanQuery, limit = 6)
        }.getOrDefault("")
        val baseSystemPrompt = buildString {
            append(
                buildAskEmreSystemPrompt(
                    tuning = tuning,
                    taskProfile = selectedTaskProfile,
                    workspacePrompt = workspacePrompt,
                    includeWorkspaceInstructions = workspace != null && (!workspace.isDefault || workspacePrompt != null),
                    includeSourceContextInstructions = includeSourceContextInstructions,
                    strictQueryMode = isStrictQueryMode,
                    agentTools = activeTools
                )
            )
            val renderedCompaction = if (tuning.qaRollingCompactionEnabled) {
                sessionCompaction?.slots?.render().orEmpty()
            } else {
                ""
            }
            if (renderedCompaction.isNotBlank()) {
                append("\n\n[Session Memory Summary]\n")
                append(renderedCompaction)
            }
            if (memoriesSnippet.isNotBlank()) {
                append("\n\n")
                append(memoriesSnippet)
            }
        }.trim()

        val budgetedCloudHistory = QaPromptBuilder.trimHistoryToBudget(
            history = conversationHistory,
            maxTurns = wsHistoryDepth,
            maxChars = EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(appCtx).qaCloudHistoryCharBudget)
        )
        val chatMessages = buildList {
            budgetedCloudHistory.forEach { (userTurn, assistantTurn) ->
                if (userTurn.isNotBlank()) add(AiChatMessage("user", userTurn))
                if (assistantTurn.isNotBlank()) add(AiChatMessage("assistant", assistantTurn))
            }
            sourceContextMessage?.let(::add)
            add(AiChatMessage("user", cleanQuery, images = attachedImages))
        }

        var cloudError: String? = null
        var localError: String? = null
        var effectiveSystemPrompt = baseSystemPrompt
        suspend fun prepareRequest(
            messages: List<AiChatMessage>,
            modelLabel: String,
            maxTokens: Int,
            agentToolsEnabled: Boolean
        ): VaultAiRequestDraft {
            val reviewed = onRequestReview(
                VaultAiRequestDraft(
                    systemPrompt = effectiveSystemPrompt,
                    messages = messages,
                    modelLabel = modelLabel,
                    temperature = wsTemperature,
                    maxTokens = maxTokens,
                    vaultGroundingEnabled = effectiveUseVault,
                    agentToolsEnabled = agentToolsEnabled,
                    requestPurpose = selectedTaskProfile.title
                )
            ) ?: throw CancellationException("AI request cancelled before sending")
            effectiveSystemPrompt = reviewed.systemPrompt
            return reviewed.copy(systemPrompt = effectiveSystemPrompt)
        }

        if (usingCloud && remoteConfig != null) {
            val cloudResult = QaCloudExecutionEngine.executeCloudTurn(
                appCtx = appCtx,
                remoteConfig = remoteConfig,
                tuning = tuning,
                chatMessages = chatMessages,
                activeTools = activeTools,
                toolScope = ToolExecutionScope(workspaceName = workspace?.name, citations = citations),
                citations = citations,
                currentSystemPrompt = { effectiveSystemPrompt },
                prepareRequest = ::prepareRequest,
                onStatus = onStatus,
                onDelta = onDelta
            )
            cloudResult.onSuccess { return@withContext it }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    cloudError = err.message ?: "Cloud LLM request failed"
                }
        }

        if (engineMode != AskLlmEngineMode.CLOUD && installedModel != null) {
            val (model, gguf) = installedModel
            val localResult = QaLocalExecutionEngine.executeLocalTurn(
                appCtx = appCtx,
                model = model,
                gguf = gguf,
                cleanQuery = cleanQuery,
                conversationHistory = conversationHistory,
                wsHistoryDepth = wsHistoryDepth,
                sourceContextMessage = sourceContextMessage,
                attachedImages = attachedImages,
                tuning = tuning,
                citations = citations,
                prepareRequest = ::prepareRequest,
                onStatus = onStatus,
                onDelta = onDelta
            )
            localResult.onSuccess { return@withContext it }
                .onFailure { err ->
                    if (err is CancellationException) throw err
                    localError = err.message ?: "On-device model returned an empty response"
                }
        }

        val fallbackMsg = QaLocalExecutionEngine.buildFallbackErrorMessage(cloudError, localError, engineMode)
        onDelta(fallbackMsg)
        VaultQaAnswer(
            answerText = fallbackMsg,
            citations = citations,
            engineLabel = "Setup required",
            isExtractiveFallback = true
        )
    }

    internal fun selectDiverseChunks(
        ranked: List<GroundedContextChunk>,
        limit: Int,
        maxPerUri: Int = QaPassageRetriever.MAX_CHUNKS_PER_URI,
        maxJaccardOverlap: Float = 0.68f
    ): List<GroundedContextChunk> = QaPassageRetriever.selectDiverseChunks(
        ranked = ranked,
        limit = limit,
        maxPerUri = maxPerUri,
        maxJaccardOverlap = maxJaccardOverlap
    )

    internal fun extractSectionLabel(chunkText: String, chunkIndex: Int): String? =
        QaPassageRetriever.extractSectionLabel(chunkText, chunkIndex)
}
