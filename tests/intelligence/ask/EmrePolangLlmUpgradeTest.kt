package com.amresalehin.emregallery.intelligence.ask

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.core.preferences.EmreLimitsConfig
import com.amresalehin.emregallery.core.preferences.EmreLimitsStore
import com.amresalehin.emregallery.pkm.vault.KnowledgeIndexingSettings
import com.amresalehin.emregallery.pkm.vault.ToolExecutionResult
import com.amresalehin.emregallery.pkm.vault.ToolExecutionScope
import com.amresalehin.emregallery.pkm.vault.EmreGalleryAgentTools
import com.amresalehin.emregallery.pkm.vault.EmreGallerySearchHandle
import com.amresalehin.emregallery.pkm.vault.EmreGallerySearchHandleStore
import com.amresalehin.emregallery.pkm.vault.EmreMediaIndexCache
import com.amresalehin.emregallery.pkm.vault.MediaRow
import com.amresalehin.emregallery.pkm.vault.EmreWebViewBrowserTool
import com.amresalehin.emregallery.pkm.vault.VaultAgentLoop
import com.amresalehin.emregallery.pkm.vault.VaultAgentTool
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmrePolangLlmUpgradeTest {

    @Test
    fun `EmreToolLoopGuard trips on periodic A-B cycle and ignores advancing pagination`() {
        val guard = EmreToolLoopGuard(maxPeriod = 3, minRepeats = 3, maxConsecutiveErrorRounds = 4)

        // Advancing outputs must NOT trip the guard
        assertFalse(guard.checkAndRecord(listOf(EmreToolLoopGuard.RoundSignal("vault_search", "page 1 results", false))))
        assertFalse(guard.checkAndRecord(listOf(EmreToolLoopGuard.RoundSignal("vault_search", "page 2 results", false))))
        assertFalse(guard.checkAndRecord(listOf(EmreToolLoopGuard.RoundSignal("vault_search", "page 3 results", false))))
        assertFalse(guard.tripped)

        // Period-2 A->B cycle repeated 3 times MUST trip on the 6th entry
        guard.reset()
        val a = listOf(EmreToolLoopGuard.RoundSignal("vault_search", "no matches", false))
        val b = listOf(EmreToolLoopGuard.RoundSignal("graph_query", "empty graph", false))
        assertFalse(guard.checkAndRecord(a))
        assertFalse(guard.checkAndRecord(b))
        assertFalse(guard.checkAndRecord(a))
        assertFalse(guard.checkAndRecord(b))
        assertFalse(guard.checkAndRecord(a))
        assertTrue(guard.checkAndRecord(b))
        assertEquals(EmreToolLoopGuard.TRIPPED_REASON, guard.trippedReason)
    }

    @Test
    fun `EmreToolLoopGuard trips on consecutive all-error rounds even when messages vary`() {
        val guard = EmreToolLoopGuard(maxConsecutiveErrorRounds = 3)
        assertFalse(guard.checkAndRecord(listOf(EmreToolLoopGuard.RoundSignal("web_fetch", "timeout #1", true))))
        assertFalse(guard.checkAndRecord(listOf(EmreToolLoopGuard.RoundSignal("web_fetch", "timeout #2", true))))
        assertTrue(guard.checkAndRecord(listOf(EmreToolLoopGuard.RoundSignal("web_fetch", "timeout #3", true))))
        assertEquals(EmreToolLoopGuard.CONSECUTIVE_ERRORS_REASON, guard.trippedReason)
    }

    @Test
    fun `EmreParallelToolPolicy parallelizes read-only batches and serializes writes`() {
        assertTrue(EmreParallelToolPolicy.canParallelize(listOf("vault_search", "graph_query", "web_search")))
        assertFalse(EmreParallelToolPolicy.canParallelize(listOf("vault_search")))
        assertFalse(EmreParallelToolPolicy.canParallelize(listOf("vault_search", "vault_save_note")))
    }

    @Test
    fun `EmreSessionCompactor merges 4-slot summaries incrementally and survives generator failures`() = runBlocking {
        val longHistory = (1..8).map { i ->
            "User turn $i asking about vault://notes/file_$i.md with extra context " + "x".repeat(400) to
                "Assistant reply $i summarizing details " + "y".repeat(400)
        }

        val compactor = EmreSessionCompactor(
            generator = { prompt ->
                assertTrue(prompt.contains("vault://notes/file_1.md"))
                assertTrue(prompt.contains("negative constraints"))
                EmreCompactionSlots(
                    intent = "Organize study notes",
                    decisions = listOf("Exclude screenshots"),
                    todos = listOf("Review chapter 3"),
                    entities = listOf("vault://notes/file_1.md")
                )
            },
            triggerBudgetTokens = 200,
            protectedRecentTurns = 4
        )

        val v1 = compactor.maybeCompact(longHistory, previous = null, nowMillis = 1000L)
        assertNotNull(v1)
        assertEquals(1, v1!!.version)
        assertEquals(4, v1.compactedUpToTurnIndex)
        assertEquals("Organize study notes", v1.slots.intent)

        // Round-trip JSON persistence
        val decoded = EmreSessionCompaction.decode(v1.encode())
        assertEquals(v1, decoded)
        assertNull(EmreSessionCompaction.decode("{corrupted"))

        // Failing generator must silently preserve previous summary
        val failingCompactor = EmreSessionCompactor(
            generator = { error("network down") },
            triggerBudgetTokens = 100,
            protectedRecentTurns = 2
        )
        val preserved = failingCompactor.maybeCompact(longHistory, previous = v1)
        assertEquals(v1, preserved)
    }

    @Test
    fun `EmrePrivacyGuard classifies restricted inputs and prefers local execution`() {
        val guard = EmrePrivacyGuard(EmrePrivacyPolicyMode.BALANCED)
        assertEquals(EmrePrivacyLevel.PUBLIC, guard.classify("Summarize my notes on constitutional law"))
        assertEquals(EmrePrivacyLevel.SENSITIVE, guard.classify("Search my photos from Kolkata"))
        assertEquals(EmrePrivacyLevel.RESTRICTED, guard.classify("22.5280, 88.3650"))
        assertEquals(EmrePrivacyLevel.RESTRICTED, guard.classify("Inspect face_embedding for cluster 4"))

        assertTrue(guard.shouldPreferLocalExecution("22.5280, 88.3650", hasLocalModel = true))
        assertFalse(guard.shouldPreferLocalExecution("22.5280, 88.3650", hasLocalModel = false))
        assertFalse(guard.shouldPreferLocalExecution("Search my photos", hasLocalModel = true))

        val redacted = guard.redactRestrictedTokens("Key is sk-1234567890abcdef1234 at 22.5280, 88.3650")
        assertTrue(redacted.contains("[REDACTED_SECRET]"))
        assertTrue(redacted.contains("[REDACTED_COORDINATES]"))
    }

    @Test
    fun `EmreChatPromptRules renders modular sections deterministically`() {
        val withTools = EmreChatPromptRules.render(includeTools = true, includeCitations = true)
        assertTrue(withTools.contains("[Tool Routing Policy]"))
        assertTrue(withTools.contains("[Convergence Rules]"))
        assertTrue(withTools.contains("[Grounded Citation Rules]"))

        val withoutTools = EmreChatPromptRules.render(includeTools = false, includeCitations = false)
        assertFalse(withoutTools.contains("[Tool Routing Policy]"))
        assertFalse(withoutTools.contains("[Grounded Citation Rules]"))
        assertTrue(withoutTools.contains("[Multi-Turn Refinement Rules]"))
    }

    @Test
    fun `EmreTurnUsageAccumulator sums multi-round token usage`() {
        val acc = EmreTurnUsageAccumulator()
        assertNull(acc.snapshot())
        acc.record(120, 45)
        acc.record(280, 90)
        val snap = acc.snapshot()
        assertNotNull(snap)
        assertEquals(400, snap!!.promptTokens)
        assertEquals(135, snap.completionTokens)
        assertEquals(535, acc.totalTokens)
        acc.reset()
        assertNull(acc.snapshot())
    }

    @Test
    fun `VaultAgentLoop runNative executes read-only tools in parallel and aggregates usage`() = runBlocking {
        val appCtx = ApplicationProvider.getApplicationContext<Context>()
        val concurrentCounter = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)

        fun makeReadTool(toolName: String): VaultAgentTool = object : VaultAgentTool {
            override val name = toolName
            override val description = "Test $toolName"
            override val parametersSchema = JSONObject("""{"type":"object","properties":{}}""")
            override val requiresUserConfirmation = false
            override suspend fun execute(context: Context, args: JSONObject, scope: ToolExecutionScope): ToolExecutionResult {
                val now = concurrentCounter.incrementAndGet()
                maxConcurrent.updateAndGet { prev -> maxOf(prev, now) }
                delay(40)
                concurrentCounter.decrementAndGet()
                return ToolExecutionResult(true, "result_from_$toolName")
            }
        }

        var step = 0
        val result = VaultAgentLoop.runNative(
            context = appCtx,
            initialMessages = listOf(AiChatMessage("user", "Check vault and graph")),
            tools = listOf(makeReadTool("vault_search"), makeReadTool("graph_query")),
            scope = ToolExecutionScope()
        ) { _, _ ->
            step++
            if (step == 1) {
                AiStreamTurnResult(
                    text = "",
                    toolCalls = listOf(
                        AiToolCall("c1", "vault_search", "{}"),
                        AiToolCall("c2", "graph_query", "{}")
                    ),
                    usage = AiTokenUsage(100, 20)
                )
            } else {
                AiStreamTurnResult(
                    text = "Found both vault and graph results.",
                    toolCalls = emptyList(),
                    usage = AiTokenUsage(180, 35)
                )
            }
        }

        assertEquals("Found both vault and graph results.", result.finalText)
        assertEquals(2, result.traces.size)
        assertEquals(2, maxConcurrent.get())
        assertEquals(280, result.tokenUsage?.promptTokens)
        assertEquals(55, result.tokenUsage?.completionTokens)
        assertFalse(result.loopGuardTripped)
    }

    @Test
    fun `KnowledgeIndexingSettings persists and resets Agent Engine settings`() {
        val appCtx = ApplicationProvider.getApplicationContext<Context>()
        KnowledgeIndexingSettings.resetAgentEngineSettings(appCtx)

        val defaults = KnowledgeIndexingSettings.load(appCtx)
        assertTrue(defaults.qaNativeToolsEnabled)
        assertTrue(defaults.qaParallelReadOnlyTools)
        assertTrue(defaults.qaRollingCompactionEnabled)
        assertTrue(defaults.qaStreamingPacingEnabled)
        assertEquals("BALANCED", defaults.qaPrivacyPolicyMode)
        assertEquals(KnowledgeIndexingSettings.DEFAULT_QA_MAX_AGENT_ITERATIONS, defaults.qaMaxAgentIterations)

        KnowledgeIndexingSettings.saveAgentEngineSettings(
            context = appCtx,
            nativeToolsEnabled = false,
            parallelReadOnlyTools = false,
            rollingCompactionEnabled = false,
            streamingPacingEnabled = false,
            privacyPolicyMode = "STRICT",
            maxAgentIterations = 12
        )
        val updated = KnowledgeIndexingSettings.load(appCtx)
        assertFalse(updated.qaNativeToolsEnabled)
        assertFalse(updated.qaParallelReadOnlyTools)
        assertFalse(updated.qaRollingCompactionEnabled)
        assertFalse(updated.qaStreamingPacingEnabled)
        assertEquals("STRICT", updated.qaPrivacyPolicyMode)
        assertEquals(12, updated.qaMaxAgentIterations)

        KnowledgeIndexingSettings.resetAgentEngineSettings(appCtx)
        val reset = KnowledgeIndexingSettings.load(appCtx)
        assertEquals("BALANCED", reset.qaPrivacyPolicyMode)
        assertEquals(KnowledgeIndexingSettings.DEFAULT_QA_MAX_AGENT_ITERATIONS, reset.qaMaxAgentIterations)
    }

    // -------------------------------------------------------------------------
    // 6. Gallery Agent Tools, Rich Artifacts & WebView Browser Tool
    // -------------------------------------------------------------------------

    @Test
    fun `DrawChartTool emits ChartCard artifact with labels and values`() = runBlocking {
        val tool = EmreGalleryAgentTools.DrawChartTool
        val args = JSONObject().apply {
            put("chart_type", "bar")
            put("title", "Photos by Year")
            put("labels", org.json.JSONArray(listOf("2024", "2025", "2026")))
            put("values", org.json.JSONArray(listOf(420.0, 610.0, 185.0)))
            put("unit", "photos")
        }
        val res = tool.execute(
            context = ApplicationProvider.getApplicationContext(),
            args = args,
            scope = ToolExecutionScope()
        )
        assertTrue(res.success)
        assertEquals(1, res.artifacts.size)
        val chart = res.artifacts.first() as EmreChatArtifact.ChartCard
        assertEquals("bar", chart.chartType)
        assertEquals("Photos by Year", chart.title)
        assertEquals(listOf("2024", "2025", "2026"), chart.labels)
        assertEquals(3, chart.values.size)
        assertEquals("photos", chart.unit)
    }

    @Test
    fun `EmreGallerySearchHandleStore persists and clears session handle`() {
        EmreGallerySearchHandleStore.clear()
        assertNull(EmreGallerySearchHandleStore.get())
        EmreGallerySearchHandleStore.save(
            EmreGallerySearchHandle(
                mediaUris = listOf("content://media/external/images/media/10"),
                query = "beach",
                personName = "Jui"
            )
        )
        val saved = EmreGallerySearchHandleStore.get()
        assertNotNull(saved)
        assertEquals("beach", saved?.query)
        assertEquals("Jui", saved?.personName)
        EmreGallerySearchHandleStore.clear()
        assertNull(EmreGallerySearchHandleStore.get())
    }

    @Test
    fun `EmreWebViewBrowserTool blocks private SSRF URLs and decodes JS strings`() = runBlocking {
        val res = EmreWebViewBrowserTool.execute(
            context = ApplicationProvider.getApplicationContext(),
            args = JSONObject().put("url", "http://127.0.0.1:8080/admin"),
            scope = ToolExecutionScope()
        )
        assertFalse(res.success)
        assertTrue(res.content.contains("Blocked", ignoreCase = true))

        val decoded = EmreWebViewBrowserTool.unquoteJsString("\"Hello\\nWorld\\t!\"")
        assertEquals("Hello\nWorld\t!", decoded)
    }

    @Test
    fun `EmreParallelToolPolicy parallelizes gallery and browser reads but not photo edits`() {
        val readBatch = listOf(
            AiToolCall("c1", "gallery_search", "{}"),
            AiToolCall("c2", "gallery_list_people", "{}"),
            AiToolCall("c3", "browser_extract_page", "{}")
        )
        assertTrue(EmreParallelToolPolicy.canParallelize(readBatch.map { it.name }))

        val mixedBatch = listOf(
            AiToolCall("c1", "gallery_search", "{}"),
            AiToolCall("c2", "develop_edit_photo", "{}")
        )
        assertFalse(EmreParallelToolPolicy.canParallelize(mixedBatch.map { it.name }))
    }

    @Test
    fun `EmreMediaIndexCache returns cached rows within TTL and reloads after expiry`() {
        EmreMediaIndexCache.clear()
        val loads = AtomicInteger(0)
        val first = EmreMediaIndexCache.getOrLoad(null, null, 2000, nowMs = 1_000L) {
            loads.incrementAndGet()
            listOf(MediaRow("content://media/1", "IMG_001.jpg", 1_000L, 1024L))
        }
        val second = EmreMediaIndexCache.getOrLoad(null, null, 2000, nowMs = 15_000L) {
            loads.incrementAndGet()
            listOf(MediaRow("content://media/2", "IMG_002.jpg", 2_000L, 2048L))
        }
        assertEquals(1, loads.get())
        assertEquals(first, second)

        val third = EmreMediaIndexCache.getOrLoad(null, null, 2000, nowMs = 40_000L) {
            loads.incrementAndGet()
            listOf(MediaRow("content://media/3", "IMG_003.jpg", 3_000L, 4096L))
        }
        assertEquals(2, loads.get())
        assertEquals("content://media/3", third.first().uri)
    }

    @Test
    fun `EmreLimitsStore persists, resolves unlimited, and resets defaults`() {
        val appCtx = ApplicationProvider.getApplicationContext<Context>()
        EmreLimitsStore.clearMemoryCacheForTests()
        val defaults = EmreLimitsStore.reset(appCtx)
        assertEquals(128_000, defaults.qaCloudHistoryCharBudget)
        assertEquals(64_000, defaults.qaToolReadMaxChars)
        assertEquals(EmreLimitsConfig.UNLIMITED, defaults.qaMaxAttachmentChars)
        assertEquals(15, defaults.deepResearchMaxIterations)
        assertEquals(128, defaults.deepResearchMaxSources)
        assertEquals(8_000, defaults.deepResearchSnippetChars)
        assertEquals(16_384, defaults.deepResearchMaxTokens)
        assertEquals(Int.MAX_VALUE, EmreLimitsConfig.resolveLimit(defaults.pdfOcrMaxPages))
        assertEquals("Unlimited", EmreLimitsConfig.formatLimitLabel(EmreLimitsConfig.UNLIMITED))
        assertEquals("128k chars", EmreLimitsConfig.formatLimitLabel(128_000, "chars"))

        EmreLimitsStore.update(appCtx) {
            it.copy(
                qaCloudHistoryCharBudget = 48_000,
                pdfOcrMaxPages = 50,
                speechMaxTranscripts = 1_000
            )
        }
        EmreLimitsStore.clearMemoryCacheForTests()
        val reloaded = EmreLimitsStore.load(appCtx)
        assertEquals(48_000, reloaded.qaCloudHistoryCharBudget)
        assertEquals(50, reloaded.pdfOcrMaxPages)
        assertEquals(1_000, reloaded.speechMaxTranscripts)

        EmreLimitsStore.reset(appCtx)
        assertEquals(128_000, EmreLimitsStore.load(appCtx).qaCloudHistoryCharBudget)
    }
}
