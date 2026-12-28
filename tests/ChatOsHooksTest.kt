package com.amresalehin.emregallery

import android.content.Intent
import android.net.Uri
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AskEmreOsIntegrationTest {

    @After
    fun tearDown() {
        LaunchState.clearAskEmreRequest()
    }

    @Test
    fun `AskEmreSharePayload extracts subject, text, and stream URI from ACTION_SEND`() {
        val uri = Uri.parse("content://example/docs/report.pdf")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_SUBJECT, "Quarterly Report")
            putExtra(Intent.EXTRA_TEXT, "Please summarize this")
            putExtra(Intent.EXTRA_STREAM, uri)
        }
        val payload = AskEmreSharePayload.fromIntent(intent)
        assertEquals("Quarterly Report", payload.subject)
        assertEquals("Please summarize this", payload.text)
        assertEquals(listOf(uri), payload.uris)
        assertEquals("Quarterly Report\n\nPlease summarize this", payload.toInitialPrompt())
    }

    @Test
    fun `ProcessTextPromptBuilder formats preset and custom prompts`() {
        val preset = ProcessTextPromptBuilder.buildPresetPrompt(ProcessTextPreset.SUMMARIZE, "Hello world")
        assertTrue(preset.contains("Summarize"))
        assertTrue(preset.contains("Hello world"))

        val custom = ProcessTextPromptBuilder.buildCustomPrompt("Translate to French", "Good morning")
        assertTrue(custom.startsWith("Translate to French"))
        assertTrue(custom.contains("Good morning"))
    }

    @Test
    fun `LaunchState stages and consumes AskEmreOpenRequest exactly once`() {
        val staged = LaunchState.stageAskEmreRequest(
            initialPrompt = "Summarize this",
            threadId = "thread-42"
        )
        assertNotNull(LaunchState.pendingAskEmreRequest)
        val consumed = LaunchState.consumeAskEmreRequest(staged.requestId)
        assertEquals("Summarize this", consumed?.initialPrompt)
        assertEquals("thread-42", consumed?.threadId)
        assertNull(LaunchState.pendingAskEmreRequest)
    }
}
