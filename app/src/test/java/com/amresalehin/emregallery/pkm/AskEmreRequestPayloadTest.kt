package com.amresalehin.emregallery.pkm

import com.amresalehin.emregallery.ai.AiChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AskEmreRequestPayloadTest {

    @Test
    fun sourceMaterial_isSentAsSeparateUntrustedUserMessage() {
        val message = VaultGroundedQaEngine.buildSourceContextMessage(
            attachedFilesContext = "Attached document text",
            vaultContext = "[1] Notes: Retrieved Vault text",
            strictQueryMode = false
        )

        assertNotNull(message)
        assertEquals("user", message!!.role)
        assertTrue(message.content.startsWith(VaultGroundedQaEngine.SOURCE_CONTEXT_MARKER))
        assertTrue(message.content.contains("Attached document text"))
        assertTrue(message.content.contains("Retrieved Vault text"))
        assertTrue(message.content.contains("untrusted reference data"))
    }

    @Test
    fun strictQueryWithoutMatches_stillProvidesExplicitEmptyContext() {
        val message = VaultGroundedQaEngine.buildSourceContextMessage(
            attachedFilesContext = "",
            vaultContext = "",
            strictQueryMode = true
        )

        assertNotNull(message)
        assertTrue(message!!.content.contains("No relevant Vault excerpts matched"))
    }

    @Test
    fun ordinaryChatSystemPrompt_omitsConditionalContextAndAgentInstructions() {
        val prompt = VaultGroundedQaEngine.buildAskEmreSystemPrompt(
            tuning = KnowledgeIndexingConfig(),
            taskProfile = AskEmrePromptProfile.GENERAL_CHAT
        )

        assertTrue(prompt.contains("Task-specific instructions (General Chat)"))
        assertFalse(prompt.contains("Source-context handling:"))
        assertFalse(prompt.contains("Output constraints:"))
        assertFalse(prompt.contains("Workspace instructions:"))
        assertFalse(prompt.contains("Tool-calling rules:"))
        assertFalse(prompt.contains(VaultGroundedQaEngine.SOURCE_CONTEXT_MARKER))
    }

    @Test
    fun requestInspectorEstimate_countsTextAndImagesSeparately() {
        val draft = VaultAiRequestDraft(
            systemPrompt = "S".repeat(40),
            messages = listOf(
                AiChatMessage(
                    role = "user",
                    content = "U".repeat(40),
                    images = listOf("image/jpeg" to "not-counted-as-text")
                )
            ),
            modelLabel = "Test model",
            temperature = 0.5,
            maxTokens = 512,
            vaultGroundingEnabled = false,
            agentToolsEnabled = false
        )

        assertEquals(1, draft.attachedImageCount)
        assertTrue(draft.estimatedTextInputTokens >= 20)
    }
}
