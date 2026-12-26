package com.amresalehin.emregallery.intelligence.research

import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.pkm.vault.ToolExecutionScope
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeDocumentBuilder
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.pkm.vault.VaultToolRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmreKhojResearchEngineTest {

    private val utc = ZoneId.of("UTC")
    private val fixedNowMillis = ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, utc).toInstant().toEpochMilli()

    @Test
    fun queryFilters_parseDatesFilesWordsAndDefilter() {
        val raw = """constitutional law dt>="2026-12-01" dt<"2026-12-26" file:"notes/*.md" -file:"archive/*" +"Sarkaria" -"draft" """
        val parsed = EmreKhojQueryFilters.parse(raw, nowMillis = fixedNowMillis, zoneId = utc)

        assertEquals("constitutional law", parsed.cleanQuery)
        assertNotNull(parsed.dateBounds)
        assertEquals(listOf("notes/*.md"), parsed.requiredFileGlobs)
        assertEquals(listOf("archive/*"), parsed.excludedFileGlobs)
        assertEquals(listOf("Sarkaria"), parsed.requiredTerms)
        assertEquals(listOf("draft"), parsed.excludedTerms)

        val dec15 = LocalDate.of(2026, 12, 15).atStartOfDay(utc).toInstant().toEpochMilli()
        assertTrue(
            EmreKhojQueryFilters.matches(
                parsed = parsed,
                filePath = "/vault/notes/polity.md",
                content = "Notes on Sarkaria Commission recommendations dated 15 December 2026.",
                modifiedAtMillis = dec15,
                zoneId = utc
            )
        )
        assertFalse(
            EmreKhojQueryFilters.matches(
                parsed = parsed,
                filePath = "/vault/archive/old.md",
                content = "Notes on Sarkaria Commission recommendations.",
                modifiedAtMillis = dec15,
                zoneId = utc
            )
        )
        assertFalse(
            EmreKhojQueryFilters.matches(
                parsed = parsed,
                filePath = "/vault/notes/polity.md",
                content = "Notes on Sarkaria Commission draft version.",
                modifiedAtMillis = dec15,
                zoneId = utc
            )
        )
    }

    @Test
    fun queryFilters_extractsStructuredAndNaturalDates() {
        val content = "Meeting on 2026-12-20 and follow-up 1st April 1984 plus January 2025 summary."
        val dates = EmreKhojQueryFilters.extractDatesMillis(content, zoneId = utc)
        assertTrue(dates.size >= 3)
    }

    @Test
    fun contentChunker_preservesMarkdownAncestryAndStripsLongWords() {
        val longBlob = "A".repeat(650)
        val md = """
            # Cardiology
            Intro paragraph with $longBlob inside.

            ## Heart Failure
            ACE inhibitors reduce afterload and mortality.

            ### Pharmacology
            Enalapril and lisinopril are first-line agents.
        """.trimIndent()

        val chunks = EmreKhojContentChunker.chunkMarkdown(md, "cardiology.md", maxTokens = 64, zoneId = utc)
        assertTrue(chunks.size >= 3)
        assertTrue(chunks.none { it.compiled.contains(longBlob) })
        val pharmChunk = chunks.first { it.compiled.contains("Enalapril") }
        assertTrue(pharmChunk.heading.contains("Cardiology"))
        assertTrue(pharmChunk.heading.contains("Heart Failure"))
        assertTrue(pharmChunk.heading.contains("Pharmacology"))
    }

    @Test
    fun contentChunker_parsesOrgModeHeadingsTodoAndTags() {
        val org = """
            * TODO [#A] Revise Renal Physiology :medicine:exam:
            Focus on countercurrent multiplier in Loop of Henle.
            ** DONE Read Guyton Ch 27 :reading:
            Completed summary on 2026-12-24.
        """.trimIndent()

        val chunks = EmreKhojContentChunker.chunkOrgMode(org, "study.org", maxTokens = 128, zoneId = utc)
        assertEquals(2, chunks.size)
        assertEquals("TODO", chunks[0].todoState)
        assertEquals(listOf("medicine", "exam"), chunks[0].tags)
        assertTrue(chunks[0].heading.contains("Revise Renal Physiology"))
        assertEquals("DONE", chunks[1].todoState)
        assertTrue(chunks[1].heading.contains("Revise Renal Physiology > Read Guyton Ch 27"))
        assertTrue(chunks[1].extractedDatesMillis.isNotEmpty())
    }

    @Test
    fun contentChunker_cjkTokenizationAndHashDiff() {
        assertEquals(5, EmreKhojContentChunker.tokenCount("你好世界 test"))
        val c1 = EmreKhojContentChunker.chunkPlainText("Alpha note", "a.txt", zoneId = utc)
        val c2 = EmreKhojContentChunker.chunkPlainText("Alpha note", "a.txt", zoneId = utc) +
            EmreKhojContentChunker.chunkPlainText("Beta note", "b.txt", zoneId = utc)
        val diff = EmreKhojContentChunker.diffChunks(c1.map { it.contentHash }.toSet(), c2)
        assertEquals(1, diff.unchangedHashes.size)
        assertEquals(1, diff.toAdd.size)
        assertTrue(diff.toDeleteHashes.isEmpty())
    }

    @Test
    fun cronEngine_validatesSchedulesAndComputesNextRun() {
        assertFalse(EmreCronEngine.isValid("* * * * *"))
        assertFalse(EmreCronEngine.isValid("*/5 * * * *"))
        assertTrue(EmreCronEngine.isValid("0 8 * * *"))
        assertEquals("Daily at 8:00 AM", EmreCronEngine.describe("0 8 * * *"))
        assertEquals("Every 12 hours", EmreCronEngine.describe("0 */12 * * *"))

        val next = EmreCronEngine.nextRunMillis("0 8 * * *", afterMillis = fixedNowMillis, zoneId = utc)
        assertNotNull(next)
        val expected = ZonedDateTime.of(2026, 12, 26, 8, 0, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals(expected, next)
    }

    @Test
    fun khojStore_persistsAgentsMemoriesAndAutomations() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = EmreKhojStore.getInstance(ctx)

        val agents = store.listAgents()
        assertTrue(agents.size >= 5)
        assertTrue(agents.any { it.id == EmreKhojStore.AGENT_ID_RESEARCHER })

        val custom = store.saveAgent(
            EmreAgentProfile(
                id = "",
                name = "Polity Analyst",
                description = "Indian Constitution specialist",
                persona = "Cite exact Articles and landmark cases."
            )
        )
        assertNotNull(store.getAgent(custom.id))
        assertTrue(store.deleteAgent(custom.id))

        val m1 = store.saveMemory("Prefers monochrome pill UI in Compose", EmreMemoryItem.CATEGORY_PREFERENCE, pinned = true)
        val m2 = store.saveMemory("Studying Indian Constitutional Law", EmreMemoryItem.CATEGORY_STUDY)
        val recalled = store.recallRelevantMemories("Constitutional Law articles", limit = 5)
        assertTrue(recalled.any { it.id == m1.id })
        assertTrue(recalled.any { it.id == m2.id })

        val auto = store.saveAutomation(
            EmreScheduledAutomation(
                id = "",
                title = "Morning Digest",
                prompt = "Summarize recent notes",
                cronExpression = "0 8 * * *"
            )
        )
        assertNotNull(auto.nextRunAtMillis)
        assertTrue(store.listAutomations().any { it.id == auto.id })
        assertTrue(store.deleteAutomation(auto.id))
    }

    @Test
    fun vaultToolRegistry_registersAndRunsKhojMemoryTools() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val tools = VaultToolRegistry.defaultTools()
        val names = tools.map { it.name }.toSet()
        assertTrue("save_memory" in names)
        assertTrue("recall_memories" in names)
        assertTrue("deep_research" in names)

        val saveTool = tools.first { it.name == "save_memory" }
        val recallTool = tools.first { it.name == "recall_memories" }

        val saveRes = saveTool.execute(
            ctx,
            JSONObject().put("content", "Emre uses SQLite Int8 embeddings").put("category", "Project"),
            ToolExecutionScope()
        )
        assertTrue(saveRes.success)

        val recallRes = recallTool.execute(
            ctx,
            JSONObject().put("query", "SQLite Int8"),
            ToolExecutionScope()
        )
        assertTrue(recallRes.success)
        assertTrue(recallRes.content.contains("SQLite Int8 embeddings"))
    }

    @Test
    fun deepResearchEngine_parsesPlannedQueriesJson() {
        val raw = """\x60\x60\x60json
            {"queries":[{"source":"vault","query":"renal physiology"},{"source":"web","query":"latest nephrology guidelines"},{"source":"invalid","query":"skip me"}]}
        \x60\x60\x60""".replace("\\x60", "`")
        val planned = EmreDeepResearchEngine.parsePlannedQueriesJson(raw, setOf("vault", "web"))
        assertEquals(2, planned.size)
        assertEquals("vault", planned[0].source)
        assertEquals("web", planned[1].source)
    }

    @Test
    fun webSearchProviders_parseAllSupportedBackends() {
        val searxJson = """{"results":[{"title":"Khoj AI","url":"https://khoj.dev","content":"Open source AI second brain"}]}"""
        val searxHits = EmreKhojWebSearchProviders.parseSearxngJson(searxJson, 5)
        assertEquals(1, searxHits.size)
        assertEquals("Khoj AI", searxHits[0].title)
        assertEquals("https://khoj.dev", searxHits[0].url)

        val searxHtml = """<html><body><article class="result"><h3><a href="https://example.org/a">Alpha</a></h3><p class="content">Snippet A</p></article></body></html>"""
        val searxHtmlHits = EmreKhojWebSearchProviders.parseSearxngHtml(searxHtml, 5)
        assertEquals(1, searxHtmlHits.size)
        assertEquals("Alpha", searxHtmlHits[0].title)

        val exaJson = """{"results":[{"title":"Exa Paper","url":"https://exa.ai/p","text":"Neural search summary"}]}"""
        val exaHits = EmreKhojWebSearchProviders.parseExaJson(exaJson, 5)
        assertEquals(1, exaHits.size)
        assertTrue(exaHits[0].snippet.contains("Neural search"))

        val firecrawlSearch = """{"data":{"web":[{"title":"FC Doc","url":"https://firecrawl.dev/doc","description":"Markdown scraping"}]}}"""
        val fcHits = EmreKhojWebSearchProviders.parseFirecrawlSearchJson(firecrawlSearch, 5)
        assertEquals(1, fcHits.size)
        assertEquals("FC Doc", fcHits[0].title)

        val firecrawlScrape = """{"success":true,"data":{"markdown":"# Clean Title\nBody paragraph"}}"""
        val md = EmreKhojWebSearchProviders.parseFirecrawlScrapeMarkdown(firecrawlScrape)
        assertNotNull(md)
        assertTrue(md!!.contains("# Clean Title"))

        val serperJson = """{
            "answerBox":{"title":"Direct Answer","link":"https://example.com/ans","answer":"42"},
            "organic":[{"title":"Organic Result","link":"https://example.com/org","snippet":"Details"}]
        }"""
        val serperHits = EmreKhojWebSearchProviders.parseSerperJson(serperJson, 5)
        assertEquals(2, serperHits.size)
        assertEquals("Direct Answer", serperHits[0].title)
        assertEquals("Organic Result", serperHits[1].title)

        val cseJson = """{"items":[{"title":"CSE Hit","link":"https://cse.example.com","snippet":"Google CSE snippet"}]}"""
        val cseHits = EmreKhojWebSearchProviders.parseGoogleCseJson(cseJson, 5)
        assertEquals(1, cseHits.size)
        assertEquals("CSE Hit", cseHits[0].title)
    }

    @Test
    fun providerSettings_persistSearchAndImageConfigs() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val searchCfg = EmreWebSearchConfig(
            provider = EmreWebSearchProvider.FIRECRAWL,
            baseUrl = "https://api.firecrawl.dev",
            apiKey = "fc-test-key",
            googleSearchEngineId = ""
        )
        EmreWebSearchSettings.save(ctx, searchCfg)
        val loadedSearch = EmreWebSearchSettings.load(ctx)
        assertEquals(EmreWebSearchProvider.FIRECRAWL, loadedSearch.provider)
        assertEquals("fc-test-key", loadedSearch.apiKey)

        val imageCfg = EmreImageGenConfig(
            provider = EmreImageGenProvider.REPLICATE,
            baseUrl = "https://api.replicate.com/v1",
            apiKey = "r8-test-key",
            model = "black-forest-labs/flux-schnell",
            size = "1024x1024"
        )
        EmreImageGenSettings.save(ctx, imageCfg)
        val loadedImage = EmreImageGenSettings.load(ctx)
        assertEquals(EmreImageGenProvider.REPLICATE, loadedImage.provider)
        assertEquals("r8-test-key", loadedImage.apiKey)
        assertEquals("black-forest-labs/flux-schnell", loadedImage.effectiveModel)
    }

    @Test
    fun diagramAndImageEngine_validatesMermaidExcalidrawAndImageResponses() {
        val validFence = """Here is your diagram:
```mermaid
flowchart TD
    A["Input"] --> B["Output"]
```"""
        val extracted = EmreKhojDiagramAndImageEngine.extractAndValidateMermaid(validFence)
        assertNotNull(extracted)
        assertTrue(extracted!!.startsWith("flowchart TD"))
        assertEquals(null, EmreKhojDiagramAndImageEngine.extractAndValidateMermaid("not a mermaid diagram"))

        val fallbackFlow = EmreKhojDiagramAndImageEngine.buildFallbackMermaid("Capture -> Index -> Search", "flowchart")
        assertTrue(fallbackFlow.startsWith("flowchart TD"))
        assertTrue(fallbackFlow.contains("N0[\"Capture\"]"))

        val fallbackMind = EmreKhojDiagramAndImageEngine.buildFallbackMermaid("Cardiology, Heart Failure, Arrhythmia", "mindmap")
        assertTrue(fallbackMind.startsWith("mindmap"))

        val scene = EmreKhojDiagramAndImageEngine.buildExcalidrawSceneJson(
            nodes = listOf("n1" to "Vault", "n2" to "SQLite Int8"),
            edges = listOf("n1" to "n2")
        )
        val sceneObj = JSONObject(scene)
        assertEquals("excalidraw", sceneObj.getString("type"))
        assertEquals(2, sceneObj.getInt("version"))
        assertTrue(sceneObj.getJSONArray("elements").length() >= 5)

        val openAiResp = """{"data":[{"b64_json":"iVBORw0KGgo=","url":"https://cdn.example.com/img.png"}]}"""
        val (b64, url) = EmreKhojDiagramAndImageEngine.parseOpenAiImageResponse(openAiResp)
        assertEquals("iVBORw0KGgo=", b64)
        assertEquals("https://cdn.example.com/img.png", url)

        val repArr = """{"output":["https://replicate.delivery/pbxt/test.webp"]}"""
        assertEquals("https://replicate.delivery/pbxt/test.webp", EmreKhojDiagramAndImageEngine.parseReplicateOutputUrl(repArr))
        val repStr = """{"output":"https://replicate.delivery/pbxt/single.png"}"""
        assertEquals("https://replicate.delivery/pbxt/single.png", EmreKhojDiagramAndImageEngine.parseReplicateOutputUrl(repStr))
    }

    @Test
    fun vaultToolRegistry_registersAndRunsDiagramAndImageTools() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val tools = VaultToolRegistry.defaultTools()
        val names = tools.map { it.name }.toSet()
        assertTrue("generate_mermaid_diagram" in names)
        assertTrue("generate_excalidraw_diagram" in names)
        assertTrue("generate_image" in names)

        val mermaidTool = tools.first { it.name == "generate_mermaid_diagram" }
        val mRes = mermaidTool.execute(
            ctx,
            JSONObject().put("description", "Query -> Filter -> Synthesize").put("save_to_vault", false),
            ToolExecutionScope()
        )
        assertTrue(mRes.success)
        assertTrue(mRes.content.contains("```mermaid"))

        val excalidrawTool = tools.first { it.name == "generate_excalidraw_diagram" }
        val eRes = excalidrawTool.execute(
            ctx,
            JSONObject().put("description", "Vault -> Indexer -> Research").put("save_to_vault", false),
            ToolExecutionScope()
        )
        assertTrue(eRes.success)
        assertTrue(eRes.content.contains("\"excalidraw\""))
    }

    @Test
    fun documentBuilder_routesMarkdownThroughKhojChunkerWithPerChunkHashes() {
        val blob = "X".repeat(600)
        val md = """
            # Indian Polity
            Intro $blob text.

            ## Sarkaria Commission
            Recommended permanent Inter-State Council under Article 263.
        """.trimIndent()

        val doc = MediaKnowledgeDocumentBuilder.buildForFile(
            canonicalUri = "note:///vault/polity.md",
            fileName = "polity.md",
            folderPath = "vault",
            extractedText = md,
            chunkWordLimit = 80
        )

        assertTrue(doc.chunks.isNotEmpty())
        assertEquals(doc.chunks.size, doc.chunkHashes.size)
        assertTrue(doc.chunks.none { it.contains(blob) })
        assertTrue(doc.chunks.any { it.contains("section: Indian Polity > Sarkaria Commission") })
        assertEquals(EmreKhojContentChunker.sha256(doc.chunks.first()), doc.chunkHashes.first())
    }

    @Test
    fun mediaKnowledgeStore_reusesUnchangedChunkVectorsBySha256Hash() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = MediaKnowledgeStore.getInstance(ctx)
        val uri = "note:///vault/incremental_test.md"
        val modelId = "test-khoj-diff-model"

        val v1 = MediaKnowledgeDocumentBuilder.buildForFile(
            canonicalUri = uri,
            fileName = "incremental_test.md",
            folderPath = "vault",
            extractedText = "# Section One\nStable paragraph one.\n\n## Section Two\nOriginal paragraph two.",
            chunkWordLimit = 60
        )
        val vecs = v1.chunks.mapIndexed { idx, _ -> FloatArray(4) { i -> if (i == idx % 4) 1f else 0.1f } }
        store.saveDocumentWithEmbeddings(v1, vecs, modelId = modelId, docTitle = "incremental_test.md")

        val byHash = store.getChunkEmbeddingsByHash(uri, modelId)
        assertEquals(v1.chunks.size, byHash.size)
        assertNotNull(byHash[v1.chunkHashes[0]])
    }

    @Test
    fun khojReranker_promotesExactPhraseHeadingAndCrossEncoderMatches() {
        val candidates = listOf(
            KhojRerankCandidate(
                payload = "generic",
                title = "Misc Notes",
                text = "Mentions article briefly in passing.",
                baseScore = 0.90f,
                modifiedAtMillis = fixedNowMillis - 90L * 86_400_000L
            ),
            KhojRerankCandidate(
                payload = "exact_heading",
                title = "Constitutional Law",
                text = "<document_metadata>\nsection: Part XI > Sarkaria Commission\n</document_metadata>\nSarkaria Commission recommendations on Article 263.",
                baseScore = 0.80f,
                modifiedAtMillis = fixedNowMillis - 86_400_000L
            )
        )
        val ranked = EmreKhojReranker.rerank(
            query = "Sarkaria Commission",
            candidates = candidates,
            limit = 2,
            nowMillis = fixedNowMillis
        )
        assertEquals("exact_heading", ranked.first().first)
    }
}
