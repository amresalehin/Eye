package com.amresalehin.emregallery.ai.agent

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.client.AiChatMessage
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import com.amresalehin.emregallery.ai.rag.*
import com.amresalehin.emregallery.notes.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VaultToolAndAgentLoopTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `SSRF guard blocks loopback, RFC1918, link-local, and non-http schemes`() {
        assertFalse(VaultToolRegistry.isSafePublicHttpUrl("file:///etc/passwd"))
        assertFalse(VaultToolRegistry.isSafePublicHttpUrl("http://localhost:8080/admin"))
        assertFalse(VaultToolRegistry.isSafePublicHttpUrl("http://127.0.0.1/secret") {
            arrayOf(InetAddress.getByName("127.0.0.1"))
        })
        assertFalse(VaultToolRegistry.isSafePublicHttpUrl("http://10.0.0.5/internal") {
            arrayOf(InetAddress.getByName("10.0.0.5"))
        })
        assertFalse(VaultToolRegistry.isSafePublicHttpUrl("http://192.168.1.1/router") {
            arrayOf(InetAddress.getByName("192.168.1.1"))
        })
        assertFalse(VaultToolRegistry.isSafePublicHttpUrl("http://169.254.169.254/latest/meta-data") {
            arrayOf(InetAddress.getByName("169.254.169.254"))
        })
        assertTrue(VaultToolRegistry.isSafePublicHttpUrl("https://example.com/article") {
            arrayOf(InetAddress.getByName("93.184.216.34"))
        })
    }

    @Test
    fun `path sandbox prevents directory traversal outside knowledge roots`() {
        val vaultRoot = tempFolder.newFolder("vault")
        val inside = File(vaultRoot, "notes/plan.md").apply {
            parentFile?.mkdirs()
            writeText("# Plan")
        }
        val outside = File(tempFolder.root, "secret.txt").apply { writeText("top secret") }

        assertTrue(VaultToolRegistry.isPathInsideKnowledgeRoots(inside.absolutePath, listOf(vaultRoot)))
        assertFalse(VaultToolRegistry.isPathInsideKnowledgeRoots(outside.absolutePath, listOf(vaultRoot)))
        assertFalse(
            VaultToolRegistry.isPathInsideKnowledgeRoots(
                "${vaultRoot.absolutePath}/../secret.txt",
                listOf(vaultRoot)
            )
        )
    }

    @Test
    fun `parseDuckDuckGoHtml extracts titles, unwrapped URLs, and snippets`() {
        val html = """
            <html><body>
              <div class="result">
                <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fkotlinlang.org%2Fdocs">Kotlin Docs</a>
                <a class="result__snippet">Official Kotlin language documentation.</a>
              </div>
            </body></html>
        """.trimIndent()
        val hits = VaultToolRegistry.parseDuckDuckGoHtml(html, maxResults = 5)
        assertEquals(1, hits.size)
        assertEquals("Kotlin Docs", hits[0].title)
        assertEquals("https://kotlinlang.org/docs", hits[0].url)
        assertEquals("Official Kotlin language documentation.", hits[0].snippet)
    }

    @Test
    fun `VaultAgentLoop executes multi-step tool call and blocks duplicate loop`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val fakeTool = object : VaultAgentTool {
            override val name = "echo_tool"
            override val description = "Echo input"
            override val parametersSchema = JSONObject()
            override val requiresUserConfirmation = false
            override suspend fun execute(
                context: Context,
                args: JSONObject,
                scope: ToolExecutionScope
            ): ToolExecutionResult = ToolExecutionResult(true, "ECHO:${args.optString("msg")}")
        }

        var step = 0
        val result = VaultAgentLoop.run(
            context = ctx,
            initialMessages = listOf(AiChatMessage("user", "Echo hello")),
            tools = listOf(fakeTool),
            scope = ToolExecutionScope(),
            invokeModel = { _, _ ->
                step++
                when (step) {
                    1 -> """<tool_call>{"name":"echo_tool","arguments":{"msg":"hello"}}</tool_call>"""
                    2 -> """<tool_call>{"name":"echo_tool","arguments":{"msg":"hello"}}</tool_call>"""
                    else -> "Final answer: ECHO:hello"
                }
            }
        )

        assertEquals("Final answer: ECHO:hello", result.finalText)
        assertEquals(1, result.traces.size)
        assertEquals("echo_tool", result.traces[0].toolName)
        assertTrue(result.traces[0].success)
    }

    @Test
    fun `parseToolCall recovers trailing commas in JSON`() {
        val parsed = VaultAgentLoop.parseToolCall(
            """<tool_call>{"name": "web_search", "arguments": {"query": "Android 15",}}</tool_call>"""
        )
        assertNotNull(parsed)
        assertEquals("web_search", parsed!!.name)
        assertEquals("Android 15", parsed.arguments.optString("query"))
    }
}
