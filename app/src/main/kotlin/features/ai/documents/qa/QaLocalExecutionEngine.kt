package com.amresalehin.emre.ai.documents.qa

import android.content.Context
import com.amresalehin.emre.ai.agent.VaultAssistantActions
import com.amresalehin.emre.ai.client.AiChatMessage
import com.amresalehin.emre.ai.documents.AskLlmEngineMode
import com.amresalehin.emre.ai.documents.AskLlmEngineSummary
import com.amresalehin.emre.ai.documents.KnowledgeIndexingConfig
import com.amresalehin.emre.ai.documents.VaultAiRequestDraft
import com.amresalehin.emre.ai.documents.VaultQaAnswer
import com.amresalehin.emre.ai.documents.VaultQaCitation
import com.amresalehin.emre.ai.ocr.aireader.AiOcrEnricher
import com.amresalehin.emre.ai.ocr.aireader.LlamaCppBridge
import com.amresalehin.emre.ai.ocr.aireader.LlamaTokenCallback
import com.amresalehin.emre.ai.ocr.aireader.LocalVlmVisionAnalyzer
import com.amresalehin.emre.ai.ocr.aireader.VlmModelManager
import com.amresalehin.emre.ai.ocr.aireader.VlmOcrModel
import com.amresalehin.emre.core.preferences.AiConfig
import com.amresalehin.emre.core.preferences.AiFeatureSlot
import com.amresalehin.emre.core.preferences.AiPreferencesManager
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

internal data class ResolvedEngineAvailability(
    val remoteConfig: AiConfig?,
    val cloudAvailable: Boolean,
    val installedLocal: Pair<VlmOcrModel, File>?
)

/**
 * Engine availability inspection, on-device GGUF vision/text streaming execution via
 * [LlamaCppBridge], and user-facing fallback error formatting.
 */
internal object QaLocalExecutionEngine {

    private const val DEFAULT_THREADS = 4

    suspend fun resolveEngineAvailability(
        appCtx: Context,
        featureSlot: AiFeatureSlot
    ): ResolvedEngineAvailability {
        val remoteConfig = runCatching { AiPreferencesManager(appCtx).currentConfigFor(featureSlot) }.getOrNull()
        val cloudAvailable = remoteConfig != null &&
            remoteConfig.enabled &&
            remoteConfig.isConfigured &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(remoteConfig.baseUrl)

        val installedModel = runCatching {
            if (!LlamaCppBridge.isAvailable()) return@runCatching null
            val model = AiOcrEnricher.installedModels(appCtx).firstOrNull() ?: return@runCatching null
            val gguf = VlmModelManager.ggufFile(appCtx, model)
            if (VlmModelManager.isValidGgufFile(gguf)) model to gguf else null
        }.getOrNull()

        return ResolvedEngineAvailability(
            remoteConfig = remoteConfig,
            cloudAvailable = cloudAvailable,
            installedLocal = installedModel
        )
    }

    suspend fun resolveActiveEngineSummary(
        context: Context,
        mode: AskLlmEngineMode = AskLlmEngineMode.AUTO,
        featureSlot: AiFeatureSlot = AiFeatureSlot.ASK_EMRE
    ): AskLlmEngineSummary {
        val availability = resolveEngineAvailability(context.applicationContext, featureSlot)
        val cloudLabel = if (availability.cloudAvailable) {
            availability.remoteConfig!!.modelId.trim().ifBlank { "Cloud LLM" }
        } else {
            null
        }
        val installedLocal = availability.installedLocal?.first?.shortName

        val activeLabel = when (mode) {
            AskLlmEngineMode.CLOUD -> cloudLabel ?: "Cloud not configured"
            AskLlmEngineMode.LOCAL -> installedLocal ?: "No local GGUF model"
            AskLlmEngineMode.AUTO -> cloudLabel ?: installedLocal ?: "No LLM configured"
        }
        val hasRequestedLlm = when (mode) {
            AskLlmEngineMode.CLOUD -> cloudLabel != null
            AskLlmEngineMode.LOCAL -> installedLocal != null
            AskLlmEngineMode.AUTO -> cloudLabel != null || installedLocal != null
        }
        return AskLlmEngineSummary(
            cloudModelLabel = cloudLabel,
            localModelLabel = installedLocal,
            activeLabel = activeLabel,
            hasAnyLlm = hasRequestedLlm
        )
    }

    suspend fun executeLocalTurn(
        appCtx: Context,
        model: VlmOcrModel,
        gguf: File,
        cleanQuery: String,
        conversationHistory: List<Pair<String, String>>,
        wsHistoryDepth: Int,
        sourceContextMessage: AiChatMessage?,
        attachedImages: List<Pair<String, String>>,
        tuning: KnowledgeIndexingConfig,
        citations: List<VaultQaCitation>,
        prepareRequest: suspend (
            messages: List<AiChatMessage>,
            modelLabel: String,
            maxTokens: Int,
            agentToolsEnabled: Boolean
        ) -> VaultAiRequestDraft,
        onStatus: suspend (String) -> Unit,
        onDelta: suspend (String) -> Unit
    ): Result<VaultQaAnswer> {
        val budgetedLocalHistory = QaPromptBuilder.trimHistoryToBudget(
            history = conversationHistory,
            maxTurns = wsHistoryDepth,
            maxChars = QaPromptBuilder.LOCAL_HISTORY_CHAR_BUDGET
        )
        val localMessages = buildList {
            budgetedLocalHistory.forEach { (userTurn, assistantTurn) ->
                if (userTurn.isNotBlank()) add(AiChatMessage("user", userTurn))
                if (assistantTurn.isNotBlank()) add(AiChatMessage("assistant", assistantTurn))
            }
            sourceContextMessage?.let(::add)
            add(AiChatMessage("user", cleanQuery, images = attachedImages))
        }
        val localRequest = prepareRequest(
            localMessages,
            model.shortName,
            tuning.qaMaxResponseTokens,
            false
        )
        val localPrompt = QaPromptBuilder.buildLocalPlainPrompt(localRequest, cleanQuery)

        if (attachedImages.isNotEmpty()) {
            val mmproj = VlmModelManager.mmprojFile(appCtx, model)
            if (mmproj.exists() && VlmModelManager.isValidGgufFile(mmproj)) {
                onStatus("Analyzing image on-device (${model.shortName})…")
                val firstImageBase64 = attachedImages.first().second
                val bitmap = QaPromptBuilder.decodeBase64ImageToBitmap(firstImageBase64)
                    ?: return Result.failure(IllegalStateException("Could not decode attached image for on-device vision."))
                val visionResult = QaPromptBuilder.suspendRunCatching {
                    try {
                        val rgb = LlamaCppBridge.bitmapToRgbBytes(bitmap)
                        LlamaCppBridge.extractDocumentRgb(
                            modelPath = gguf.absolutePath,
                            mmprojPath = mmproj.absolutePath,
                            rgbBytes = rgb,
                            width = bitmap.width,
                            height = bitmap.height,
                            prompt = localPrompt,
                            maxTokens = localRequest.maxTokens,
                            threads = DEFAULT_THREADS
                        )
                    } finally {
                        bitmap.recycle()
                    }
                }
                val visionText = visionResult.getOrNull()?.let { QaPromptBuilder.sanitizeLocalGeneration(it) }
                return if (!visionText.isNullOrBlank()) {
                    val (cleanAnswer, actions) = VaultAssistantActions.parseActionsFromAnswer(visionText)
                    val finalText = cleanAnswer.ifBlank { visionText }
                    onDelta(finalText)
                    Result.success(
                        VaultQaAnswer(
                            answerText = finalText,
                            citations = citations,
                            engineLabel = "${model.shortName} (Vision)",
                            isExtractiveFallback = false,
                            suggestedActions = actions
                        )
                    )
                } else {
                    Result.failure(
                        visionResult.exceptionOrNull()
                            ?: IllegalStateException("On-device vision model returned an empty response")
                    )
                }
            } else {
                onStatus("${model.shortName} has no vision projector (mmproj); answering text-only…")
            }
        }

        onStatus("Streaming on-device (${model.shortName})…")
        val callCtx = currentCoroutineContext()
        val streamLock = Any()
        val pendingFlush = StringBuilder()
        val streamedBuilder = StringBuilder()
        val localResult = QaPromptBuilder.suspendRunCatching {
            coroutineScope {
                val flusher = launch {
                    while (isActive) {
                        delay(50L)
                        val chunk = synchronized(streamLock) {
                            if (pendingFlush.isEmpty()) "" else pendingFlush.toString().also { pendingFlush.setLength(0) }
                        }
                        if (chunk.isNotEmpty()) {
                            onDelta(chunk)
                        }
                    }
                }
                try {
                    LlamaCppBridge.generateTextStream(
                        modelPath = gguf.absolutePath,
                        prompt = localPrompt,
                        grammar = null,
                        maxTokens = localRequest.maxTokens,
                        threads = DEFAULT_THREADS,
                        temperature = localRequest.temperature.toFloat(),
                        callback = LlamaTokenCallback { piece ->
                            if (!callCtx.isActive) return@LlamaTokenCallback false
                            if (piece.isNotEmpty()) {
                                synchronized(streamLock) {
                                    pendingFlush.append(piece)
                                    streamedBuilder.append(piece)
                                }
                            }
                            callCtx.isActive
                        }
                    )
                } finally {
                    flusher.cancel()
                    val remaining = synchronized(streamLock) {
                        if (pendingFlush.isEmpty()) "" else pendingFlush.toString().also { pendingFlush.setLength(0) }
                    }
                    if (remaining.isNotEmpty() && callCtx.isActive) {
                        onDelta(remaining)
                    }
                }
            }
        }
        val rawGenerated = localResult.getOrNull()?.ifBlank { streamedBuilder.toString() }
        val generated = rawGenerated?.let { QaPromptBuilder.sanitizeLocalGeneration(it) }
        return if (!generated.isNullOrBlank()) {
            val (cleanAnswer, actions) = VaultAssistantActions.parseActionsFromAnswer(generated)
            val finalText = cleanAnswer.ifBlank { generated }
            if (streamedBuilder.isEmpty()) {
                onDelta(finalText)
            }
            Result.success(
                VaultQaAnswer(
                    answerText = finalText,
                    citations = citations,
                    engineLabel = model.shortName,
                    isExtractiveFallback = false,
                    suggestedActions = actions
                )
            )
        } else {
            Result.failure(
                localResult.exceptionOrNull()
                    ?: IllegalStateException("On-device model returned an empty response")
            )
        }
    }

    fun buildFallbackErrorMessage(
        cloudError: String?,
        localError: String?,
        engineMode: AskLlmEngineMode
    ): String = when {
        cloudError != null && localError != null ->
            "Cloud model failed ($cloudError) and on-device fallback failed ($localError). Check AI Settings."
        cloudError != null ->
            "Could not reach the configured AI model: $cloudError\n\nCheck your API key, endpoint URL, or network in AI Settings."
        localError != null ->
            "On-device model error: $localError\n\nTry shortening the prompt, switching to a cloud model, or reinstalling the GGUF model in AI Settings."
        engineMode == AskLlmEngineMode.CLOUD ->
            "No cloud or Ollama model is enabled. Open AI Settings to add an OpenAI, Gemini, Anthropic, OpenRouter, or Ollama endpoint."
        engineMode == AskLlmEngineMode.LOCAL ->
            "No on-device GGUF model is installed. Open AI Settings to download a local model, or switch engine mode to Auto / Cloud."
        else ->
            "No LLM is configured yet. Tap the model pill above to open AI Settings and connect Gemini, OpenAI, Anthropic, Ollama, or download an on-device GGUF model."
    }
}
