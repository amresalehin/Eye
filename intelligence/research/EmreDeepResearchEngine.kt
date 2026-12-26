package com.amresalehin.emregallery.intelligence.research

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import com.amresalehin.emregallery.intelligence.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaCppBridge
import com.amresalehin.emregallery.intelligence.ocr.vlm.LlamaTokenCallback
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.core.preferences.EmreLimitsConfig
import com.amresalehin.emregallery.core.preferences.EmreLimitsStore
import com.amresalehin.emregallery.intelligence.ask.AiChatMessage
import com.amresalehin.emregallery.intelligence.ask.CustomAiClient
import com.amresalehin.emregallery.intelligence.ocr.vlm.LocalVlmVisionAnalyzer
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.ToolExecutionScope
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.vault.VaultQaCitation
import com.amresalehin.emregallery.pkm.vault.VaultToolRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class PlannedResearchSubQuery(
    val source: String, // "vault" | "web"
    val query: String
)

data class ResearchIterationRecord(
    val iteration: Int,
    val plannedQueries: List<PlannedResearchSubQuery>,
    val vaultHitsCount: Int,
    val webHitsCount: Int,
    val statusNote: String
)

data class EmreResearchReport(
    val query: String,
    val parsedFilters: ParsedKhojQuery,
    val agentName: String,
    val answerMarkdown: String,
    val citations: List<VaultQaCitation>,
    val iterations: List<ResearchIterationRecord>,
    val followUpQuestions: List<String>,
    val usedLlm: Boolean,
    val durationMillis: Long
)

/**
 * Multi-step iterative Deep Research engine ported & mobile-optimized from Khoj (`routers/research.py`).
 *
 * Pipeline:
 * 1. Parse Khoj query filters (`dt>=`, `file:`, `+"exact"`, `-"exclude"`) & recall relevant user memories.
 * 2. Plan 2–4 targeted sub-queries (vault + web) respecting the selected [EmreAgentProfile]'s capabilities.
 * 3. Execute sub-queries in parallel via `coroutineScope` with query/URI deduplication.
 * 4. Reflect on evidence gaps (up to `maxIterations`, default 2 on mobile) and gather follow-ups if needed.
 * 5. Synthesize a structured Markdown report with inline `[1]`, `[2]` citations and reflective follow-up questions.
 */
object EmreDeepResearchEngine {

    const val DEFAULT_MAX_ITERATIONS = 15
    const val MAX_ALLOWED_ITERATIONS = 15
    private const val MAX_EVIDENCE_ITEMS = 128
    private const val MAX_SNIPPET_CHARS = 8_000

    private data class EvidenceItem(
        val title: String,
        val uri: String,
        val localPath: String?,
        val sourceKind: String,
        val snippet: String
    )

    suspend fun runResearch(
        context: Context,
        rawQuery: String,
        agent: EmreAgentProfile = EmreKhojStore.builtInAgents().first { it.id == EmreKhojStore.AGENT_ID_RESEARCHER },
        maxIterations: Int = DEFAULT_MAX_ITERATIONS,
        attachedImages: List<Pair<String, String>> = emptyList(),
        onStatus: suspend (String) -> Unit = {},
        onDelta: suspend (String) -> Unit = {}
    ): EmreResearchReport = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val appCtx = context.applicationContext
        val parsed = EmreKhojQueryFilters.parse(rawQuery)
        val effectiveQuery = parsed.cleanQuery.ifBlank { rawQuery.trim() }
        val store = EmreKhojStore.getInstance(appCtx)
        val memoriesBlock = if (agent.useMemories) store.formatMemoriesForPrompt(effectiveQuery, limit = 6) else ""

        val allowVault = EmreAgentToolCapability.VAULT_NOTES in agent.enabledCapabilities
        val allowWeb = EmreAgentToolCapability.WEB_SEARCH in agent.enabledCapabilities

        val aiConfig = runCatching {
            AiPreferencesManager(appCtx).currentConfigFor(AiFeatureSlot.RESEARCH)
        }.getOrNull()
        val canUseCloudLlm = aiConfig != null &&
            aiConfig.enabled &&
            aiConfig.baseUrl.isNotBlank() &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(aiConfig.baseUrl)

        val seenQueries = LinkedHashSet<String>()
        val seenUris = LinkedHashSet<String>()
        val collectedEvidence = ArrayList<EvidenceItem>()
        val iterationLogs = ArrayList<ResearchIterationRecord>()

        val drLimits = EmreLimitsStore.load(context)
        val cappedIterations = maxIterations.coerceIn(1, drLimits.deepResearchMaxIterations.coerceAtLeast(1))

        for (iter in 1..cappedIterations) {
            onStatus(if (iter == 1) "Planning research…" else "Refining search (step $iter/$cappedIterations)…")

            val subQueries = if (iter == 1) {
                planInitialSubQueries(
                    query = effectiveQuery,
                    parsed = parsed,
                    allowVault = allowVault,
                    allowWeb = allowWeb,
                    canUseCloudLlm = canUseCloudLlm,
                    aiConfig = aiConfig,
                    context = appCtx
                )
            } else {
                planFollowUpSubQueries(
                    query = effectiveQuery,
                    evidence = collectedEvidence,
                    seenQueries = seenQueries,
                    allowVault = allowVault,
                    allowWeb = allowWeb,
                    canUseCloudLlm = canUseCloudLlm,
                    aiConfig = aiConfig,
                    context = appCtx
                )
            }.filter { sq ->
                val sig = "${sq.source}:${sq.query.lowercase(Locale.ROOT)}"
                seenQueries.add(sig)
            }

            if (subQueries.isEmpty()) {
                break
            }

            onStatus("Searching ${subQueries.size} source${if (subQueries.size == 1) "" else "s"}…")

            val (vaultHits, webHits) = executeSubQueriesParallel(
                context = appCtx,
                subQueries = subQueries,
                parsedFilters = parsed
            )

            var addedVault = 0
            for (hit in vaultHits) {
                if (collectedEvidence.size >= MAX_EVIDENCE_ITEMS) break
                if (seenUris.add(hit.uri)) {
                    collectedEvidence += hit
                    addedVault++
                }
            }
            var addedWeb = 0
            for (hit in webHits) {
                if (collectedEvidence.size >= MAX_EVIDENCE_ITEMS) break
                if (seenUris.add(hit.uri)) {
                    collectedEvidence += hit
                    addedWeb++
                }
            }

            iterationLogs += ResearchIterationRecord(
                iteration = iter,
                plannedQueries = subQueries,
                vaultHitsCount = addedVault,
                webHitsCount = addedWeb,
                statusNote = "Gathered $addedVault local + $addedWeb web sources"
            )

            // Stop early if we already have rich evidence
            if (collectedEvidence.size >= 8 || (addedVault == 0 && addedWeb == 0)) {
                break
            }
        }

        val citations = collectedEvidence.mapIndexed { idx, ev ->
            VaultQaCitation(
                index = idx + 1,
                title = ev.title,
                uri = ev.uri,
                localPath = ev.localPath,
                sectionLabel = ev.sourceKind
            )
        }

        onStatus("Synthesizing report…")
        var usedLlmEngine = false
        val answerMarkdown = if (canUseCloudLlm) {
            val cloudAns = synthesizeWithCloudLlm(
                context = appCtx,
                config = aiConfig,
                agent = agent,
                query = rawQuery,
                memoriesBlock = memoriesBlock,
                evidence = collectedEvidence,
                attachedImages = attachedImages,
                onDelta = onDelta
            )
            if (!cloudAns.isNullOrBlank()) {
                usedLlmEngine = true
                cloudAns
            } else {
                synthesizeWithLocalGguf(
                    context = appCtx,
                    agent = agent,
                    query = rawQuery,
                    memoriesBlock = memoriesBlock,
                    evidence = collectedEvidence,
                    attachedImages = attachedImages,
                    onStatus = onStatus,
                    onDelta = onDelta
                )?.also { usedLlmEngine = true }
                    ?: buildExtractiveSynthesis(rawQuery, collectedEvidence).also { onDelta(it) }
            }
        } else {
            synthesizeWithLocalGguf(
                context = appCtx,
                agent = agent,
                query = rawQuery,
                memoriesBlock = memoriesBlock,
                evidence = collectedEvidence,
                attachedImages = attachedImages,
                onStatus = onStatus,
                onDelta = onDelta
            )?.also { usedLlmEngine = true }
                ?: buildExtractiveSynthesis(rawQuery, collectedEvidence).also { onDelta(it) }
        }

        val followUps = EmreReflectivePromptEngine.generateFollowUpQuestions(
            query = effectiveQuery,
            answer = answerMarkdown,
            citationTitles = citations.map { it.title }
        )

        EmreResearchReport(
            query = rawQuery,
            parsedFilters = parsed,
            agentName = agent.name,
            answerMarkdown = answerMarkdown,
            citations = citations,
            iterations = iterationLogs,
            followUpQuestions = followUps,
            usedLlm = usedLlmEngine,
            durationMillis = System.currentTimeMillis() - startedAt
        )
    }

    fun saveReportToVault(context: Context, report: EmreResearchReport, subFolder: String = "research"): File? {
        val cleanTitle = report.query.trim().take(72).ifBlank { "Research Report" }
        val body = buildString {
            appendLine("# $cleanTitle")
            appendLine()
            appendLine("_Agent: ${report.agentName} · Sources: ${report.citations.size}_")
            appendLine()
            appendLine(report.answerMarkdown.trim())
            if (report.citations.isNotEmpty()) {
                appendLine()
                appendLine("## Sources")
                report.citations.forEach { c ->
                    appendLine("- [${c.index}] ${c.title} (`${c.uri}`)")
                }
            }
        }.trim()
        return runCatching {
            KnowledgeVaultManager.saveMarkdownNote(
                context = context.applicationContext,
                title = cleanTitle,
                body = body,
                tags = listOf("research", "emre"),
                subFolder = subFolder
            )
        }.getOrNull()
    }

    private suspend fun executeSubQueriesParallel(
        context: Context,
        subQueries: List<PlannedResearchSubQuery>,
        parsedFilters: ParsedKhojQuery
    ): Pair<List<EvidenceItem>, List<EvidenceItem>> = coroutineScope {
        val webTool = VaultToolRegistry.WebSearchTool()
        val scope = ToolExecutionScope()

        val jobs = subQueries.map { sq ->
            async(Dispatchers.IO) {
                when (sq.source) {
                    "vault" -> {
                        val rawHits = runCatching {
                            UnifiedKnowledgeIndexer.searchVaultAndIndexedDocs(context, sq.query, limit = 16)
                        }.getOrDefault(emptyList())
                        val filtered = rawHits.mapNotNull { hit ->
                            val localPath = KnowledgeUri.extractLocalPath(hit.uri)
                            val file = localPath?.let { File(it) }
                            val mtime = file?.takeIf { it.exists() }?.lastModified()
                            val passes = EmreKhojQueryFilters.matches(
                                parsed = parsedFilters,
                                filePath = localPath ?: hit.title,
                                content = "${hit.title}\n${hit.snippet}",
                                modifiedAtMillis = mtime
                            )
                            if (!passes) return@mapNotNull null
                            EvidenceItem(
                                title = hit.title.ifBlank { file?.name ?: "Local File" },
                                uri = hit.uri,
                                localPath = localPath,
                                sourceKind = "Storage",
                                snippet = hit.snippet.take(MAX_SNIPPET_CHARS)
                            )
                        }
                        filtered to emptyList()
                    }
                    "web" -> {
                        val args = JSONObject().put("query", sq.query).put("max_results", 4)
                        val res = runCatching { webTool.execute(context, args, scope) }.getOrNull()
                        val webItems = if (res != null && res.success) {
                            res.discoveredCitations.mapIndexed { idx, c ->
                                EvidenceItem(
                                    title = c.title.ifBlank { "Web Result ${idx + 1}" },
                                    uri = c.uri,
                                    localPath = null,
                                    sourceKind = "Web",
                                    snippet = extractWebSnippetForTitle(res.content, c.title).take(MAX_SNIPPET_CHARS)
                                )
                            }
                        } else emptyList()
                        emptyList<EvidenceItem>() to webItems
                    }
                    else -> emptyList<EvidenceItem>() to emptyList()
                }
            }
        }

        val allVault = ArrayList<EvidenceItem>()
        val allWeb = ArrayList<EvidenceItem>()
        jobs.awaitAll().forEach { (v, w) ->
            allVault += v
            allWeb += w
        }
        allVault to allWeb
    }

    private suspend fun planInitialSubQueries(
        query: String,
        parsed: ParsedKhojQuery,
        allowVault: Boolean,
        allowWeb: Boolean,
        canUseCloudLlm: Boolean,
        aiConfig: com.amresalehin.emregallery.core.preferences.AiConfig?,
        context: Context
    ): List<PlannedResearchSubQuery> {
        val fallback = buildDeterministicSubQueries(query, allowVault, allowWeb)
        if (!canUseCloudLlm || aiConfig == null) return fallback

        val allowedSources = buildList {
            if (allowVault) add("vault")
            if (allowWeb) add("web")
        }
        if (allowedSources.isEmpty()) return emptyList()

        val plannerInstructions = EmreResearchPromptSettings.getUserInstructions(
            context,
            EmreResearchPromptSlot.QUERY_PLANNER
        )
        val plannerSystem = EmreResearchPromptSettings.getSystemPrompt(
            context,
            EmreResearchPromptSlot.QUERY_PLANNER
        )
        val prompt = buildString {
            appendLine(plannerInstructions)
            appendLine("Allowed sources: ${allowedSources.joinToString(", ")}.")
            if (parsed.filterTerms.isNotEmpty()) {
                appendLine("Active user filters: ${parsed.filterTerms.joinToString(" ")}")
            }
            appendLine("Question: $query")
        }

        val raw = runCatching {
            val sb = StringBuilder()
            CustomAiClient().streamChat(
                config = aiConfig,
                messages = listOf(AiChatMessage(role = "user", content = prompt)),
                systemPrompt = plannerSystem,
                temperature = 0.2,
                maxTokens = 320,
                onDelta = { sb.append(it) }
            ).getOrNull() ?: sb.toString()
        }.getOrNull()

        val parsedPlan = parsePlannedQueriesJson(raw, allowedSources.toSet())
        return if (parsedPlan.isNotEmpty()) parsedPlan else fallback
    }

    private suspend fun planFollowUpSubQueries(
        query: String,
        evidence: List<EvidenceItem>,
        seenQueries: Set<String>,
        allowVault: Boolean,
        allowWeb: Boolean,
        canUseCloudLlm: Boolean,
        aiConfig: com.amresalehin.emregallery.core.preferences.AiConfig?,
        context: Context
    ): List<PlannedResearchSubQuery> {
        if (!canUseCloudLlm || aiConfig == null) return emptyList()
        val allowedSources = buildList {
            if (allowVault) add("vault")
            if (allowWeb) add("web")
        }
        if (allowedSources.isEmpty()) return emptyList()

        val summary = evidence.joinToString("\n") { "- [${it.sourceKind}] ${it.title}: ${it.snippet.take(1_200)}" }
        val gapInstructions = EmreResearchPromptSettings.getUserInstructions(
            context,
            EmreResearchPromptSlot.GAP_ANALYZER
        )
        val gapSystem = EmreResearchPromptSettings.getSystemPrompt(
            context,
            EmreResearchPromptSlot.GAP_ANALYZER
        )
        val prompt = buildString {
            appendLine("Original question: $query")
            appendLine("Evidence gathered so far:")
            appendLine(summary.ifBlank { "(none)" })
            appendLine("Already tried queries: ${seenQueries.joinToString("; ")}")
            appendLine(gapInstructions)
        }

        val raw = runCatching {
            val sb = StringBuilder()
            CustomAiClient().streamChat(
                config = aiConfig,
                messages = listOf(AiChatMessage(role = "user", content = prompt)),
                systemPrompt = gapSystem,
                temperature = 0.2,
                maxTokens = 240,
                onDelta = { sb.append(it) }
            ).getOrNull() ?: sb.toString()
        }.getOrNull()

        return parsePlannedQueriesJson(raw, allowedSources.toSet()).take(2)
    }

    internal fun parsePlannedQueriesJson(
        raw: String?,
        allowedSources: Set<String>
    ): List<PlannedResearchSubQuery> {
        if (raw.isNullOrBlank()) return emptyList()
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyList()
        val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return emptyList()
        val arr = obj.optJSONArray("queries") ?: JSONArray()
        val out = ArrayList<PlannedResearchSubQuery>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val src = item.optString("source").trim().lowercase(Locale.ROOT)
            val q = item.optString("query").trim()
            if (src in allowedSources && q.isNotBlank()) {
                out += PlannedResearchSubQuery(source = src, query = q)
            }
        }
        return out
    }

    internal fun buildDeterministicSubQueries(
        query: String,
        allowVault: Boolean,
        allowWeb: Boolean
    ): List<PlannedResearchSubQuery> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        return buildList {
            if (allowVault) add(PlannedResearchSubQuery("vault", clean))
            if (allowWeb) add(PlannedResearchSubQuery("web", clean))
        }
    }

    private suspend fun synthesizeWithCloudLlm(
        context: Context,
        config: com.amresalehin.emregallery.core.preferences.AiConfig,
        agent: EmreAgentProfile,
        query: String,
        memoriesBlock: String,
        evidence: List<EvidenceItem>,
        attachedImages: List<Pair<String, String>> = emptyList(),
        onDelta: suspend (String) -> Unit
    ): String? {
        val synthesisSystem = EmreResearchPromptSettings.getSystemPrompt(
            context,
            EmreResearchPromptSlot.SYNTHESIS
        )
        val synthesisInstructions = EmreResearchPromptSettings.getUserInstructions(
            context,
            EmreResearchPromptSlot.SYNTHESIS
        )
        val systemPrompt = buildString {
            appendLine(agent.persona)
            if (memoriesBlock.isNotBlank()) {
                appendLine()
                appendLine(memoriesBlock)
            }
            appendLine()
            appendLine(synthesisSystem)
        }.trim()

        val userContent = buildString {
            appendLine(synthesisInstructions)
            appendLine()
            appendLine("Research Question: $query")
            appendLine()
            if (evidence.isEmpty()) {
                appendLine("No local storage or web documents matched the query. Answer carefully from general knowledge and note that no local/web sources were retrieved.")
            } else {
                appendLine("Retrieved Evidence:")
                evidence.forEachIndexed { idx, ev ->
                    appendLine("[${idx + 1}] (${ev.sourceKind}) ${ev.title} — ${ev.uri}")
                    appendLine(ev.snippet)
                    appendLine()
                }
            }
        }.trim()

        val acc = StringBuilder()
        val res = CustomAiClient().streamChat(
            config = config,
            messages = listOf(AiChatMessage(role = "user", content = userContent, images = attachedImages)),
            systemPrompt = systemPrompt,
            temperature = agent.temperature.toDouble(),
            maxTokens = EmreLimitsStore.load(context).deepResearchMaxTokens,
            onDelta = { chunk ->
                acc.append(chunk)
                onDelta(chunk)
            }
        )
        return res.getOrNull()?.takeIf { it.isNotBlank() } ?: acc.toString().takeIf { it.isNotBlank() }
    }

    private suspend fun synthesizeWithLocalGguf(
        context: Context,
        agent: EmreAgentProfile,
        query: String,
        memoriesBlock: String,
        evidence: List<EvidenceItem>,
        attachedImages: List<Pair<String, String>>,
        onStatus: suspend (String) -> Unit,
        onDelta: suspend (String) -> Unit
    ): String? = withContext(Dispatchers.IO) {
        if (!LlamaCppBridge.isAvailable()) return@withContext null
        val model = runCatching { DeepReadModelManager.getSelectedModel(context) }.getOrNull()
            ?: return@withContext null
        val gguf = DeepReadModelManager.ggufFile(context, model)
        if (!DeepReadModelManager.isValidGgufFile(gguf)) return@withContext null

        val synthesisSystem = EmreResearchPromptSettings.getSystemPrompt(
            context,
            EmreResearchPromptSlot.SYNTHESIS
        )
        val synthesisInstructions = EmreResearchPromptSettings.getUserInstructions(
            context,
            EmreResearchPromptSlot.SYNTHESIS
        )
        val localPrompt = buildString {
            appendLine(agent.persona)
            if (memoriesBlock.isNotBlank()) appendLine(memoriesBlock)
            appendLine(synthesisSystem)
            appendLine(synthesisInstructions)
            appendLine()
            appendLine("Question: $query")
            if (evidence.isNotEmpty()) {
                appendLine("Evidence:")
                evidence.forEachIndexed { idx, ev ->
                    appendLine("[${idx + 1}] (${ev.sourceKind}) ${ev.title}: ${ev.snippet}")
                }
            }
            appendLine()
            append("Answer:")
        }

        if (attachedImages.isNotEmpty()) {
            val mmproj = DeepReadModelManager.mmprojFile(context, model)
            if (mmproj.exists() && DeepReadModelManager.isValidGgufFile(mmproj)) {
                onStatus("Analyzing image on-device (${model.shortName})…")
                val bytes = runCatching { Base64.decode(attachedImages.first().second, Base64.DEFAULT) }.getOrNull()
                val bitmap = bytes?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
                if (bitmap != null) {
                    val out = runCatching {
                        try {
                            val rgb = LlamaCppBridge.bitmapToRgbBytes(bitmap)
                            LlamaCppBridge.extractDocumentRgb(
                                modelPath = gguf.absolutePath,
                                mmprojPath = mmproj.absolutePath,
                                rgbBytes = rgb,
                                width = bitmap.width,
                                height = bitmap.height,
                                prompt = localPrompt,
                                maxTokens = 768,
                                threads = 4
                            )
                        } finally {
                            bitmap.recycle()
                        }
                    }.getOrNull()?.trim()
                    if (!out.isNullOrBlank()) {
                        onDelta(out)
                        return@withContext out
                    }
                }
            }
        }

        onStatus("Synthesizing on-device (${model.shortName})…")
        val sb = StringBuilder()
        val callCtx = coroutineContext
        runCatching {
            LlamaCppBridge.generateTextStream(
                modelPath = gguf.absolutePath,
                prompt = localPrompt,
                grammar = null,
                maxTokens = 768,
                threads = 4,
                temperature = agent.temperature,
                callback = LlamaTokenCallback { piece ->
                    if (!callCtx.isActive) return@LlamaTokenCallback false
                    if (piece.isNotEmpty()) {
                        sb.append(piece)
                    }
                    callCtx.isActive
                }
            )
        }
        val text = sb.toString().trim()
        if (text.isNotBlank()) {
            onDelta(text)
            text
        } else {
            null
        }
    }

    private fun buildExtractiveSynthesis(query: String, evidence: List<EvidenceItem>): String {
        if (evidence.isEmpty()) {
            return "No matching local files or web results were found for \"$query\". Configure an AI provider in AI Settings for full LLM synthesis, or broaden your filters."
        }
        return buildString {
            appendLine("Found ${evidence.size} relevant source${if (evidence.size == 1) "" else "s"} for \"$query\" (extractive offline summary):")
            appendLine()
            evidence.forEachIndexed { idx, ev ->
                val cleanSnippet = ev.snippet.replace(Regex("\\s+"), " ").trim().take(240)
                appendLine("- **${ev.title}** (${ev.sourceKind}) [${idx + 1}]: $cleanSnippet")
            }
        }.trim()
    }

    private fun extractWebSnippetForTitle(rawContent: String, title: String): String {
        val lines = rawContent.lines()
        val matchIdx = lines.indexOfFirst { it.contains(title, ignoreCase = true) }
        if (matchIdx < 0) return rawContent.take(MAX_SNIPPET_CHARS)
        return lines.drop(matchIdx).take(4).joinToString(" ").trim()
    }
}

/**
 * Generates contextual reflective starter prompts and post-answer follow-up questions
 * (ported from Khoj's `ReflectiveQuestion` workflow).
 */
object EmreReflectivePromptEngine {

    fun generateStarterPrompts(context: Context, limit: Int = 4): List<String> {
        val appCtx = context.applicationContext
        val out = LinkedHashSet<String>()

        val memories = runCatching { EmreKhojStore.getInstance(appCtx).listMemories() }.getOrDefault(emptyList())
        memories.take(2).forEach { m ->
            val topic = m.content.take(48).trimEnd('.', ' ')
            if (topic.isNotBlank()) {
                out += "Summarize my recent notes related to \"$topic\""
            }
        }

        val vaultRoot = runCatching { KnowledgeVaultManager.resolveVaultRoot(appCtx) }.getOrNull()
        val recentNote = vaultRoot?.walkTopDown()
            ?.maxDepth(3)
            ?.filter { it.isFile && (it.extension.equals("md", true) || it.extension.equals("org", true)) }
            ?.sortedByDescending { it.lastModified() }
            ?.firstOrNull()
        if (recentNote != null) {
            val noteName = recentNote.nameWithoutExtension.replace('-', ' ').replace('_', ' ')
            out += "What are the key takeaways and open questions in $noteName?"
        }

        out += "Summarize everything I noted in dt>=\"last week\""
        out += "Find conflicting ideas or gaps across my recent notes"
        out += "Create a structured briefing from my latest web clips"
        out += "List open TODO items across my markdown and org files"

        return out.take(limit)
    }

    fun generateFollowUpQuestions(
        query: String,
        answer: String,
        citationTitles: List<String>
    ): List<String> {
        val out = ArrayList<String>(3)
        val firstTitle = citationTitles.firstOrNull()?.take(36)
        if (!firstTitle.isNullOrBlank()) {
            out += "Go deeper into \"$firstTitle\""
        }
        out += "Compare opposing viewpoints on ${query.trim().take(42)}"
        out += "Turn this into an actionable checklist"
        return out.take(3)
    }
}
