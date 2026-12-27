package com.amresalehin.emregallery.intelligence.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.pkm.vault.AskEmrePromptProfile
import com.amresalehin.emregallery.pkm.vault.KnowledgeIndexingConfig
import com.amresalehin.emregallery.pkm.vault.KnowledgeIndexingSettings
import com.amresalehin.emregallery.pkm.vault.VaultAiRequestDraft
import com.amresalehin.emregallery.pkm.vault.VaultGroundedQaEngine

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
        assertTrue(message!!.content.contains("No relevant local document excerpts matched"))
    }

    @Test
    fun ordinaryChatSystemPrompt_omitsConditionalContextAndAgentInstructions() {
        val prompt = VaultGroundedQaEngine.buildAskEmreSystemPrompt(
            tuning = KnowledgeIndexingConfig(),
            taskProfile = AskEmrePromptProfile.GENERAL_CHAT
        )

        assertFalse(prompt.contains("Task-specific instructions (General Chat)"))
        assertFalse(prompt.contains("Source-context handling:"))
        assertFalse(prompt.contains("Output constraints:"))
        assertFalse(prompt.contains("Workspace instructions:"))
        assertFalse(prompt.contains("Tool-calling rules:"))
        assertFalse(prompt.contains(VaultGroundedQaEngine.SOURCE_CONTEXT_MARKER))
    }

    @Test
    fun editablePromptProfilesAreEmptyByDefaultWhileRuntimeRulesRemainEnabled() {
        val config = KnowledgeIndexingConfig()
        assertEquals("", KnowledgeIndexingSettings.DEFAULT_QA_SYSTEM_PROMPT)

        AskEmrePromptProfile.entries.forEach { profile ->
            assertEquals("", config.promptFor(profile))
            assertEquals("", KnowledgeIndexingSettings.defaultPromptFor(profile))
        }

        val prompt = VaultGroundedQaEngine.buildAskEmreSystemPrompt(
            tuning = config,
            taskProfile = AskEmrePromptProfile.GENERAL_CHAT,
            includeSourceContextInstructions = true,
            strictQueryMode = true
        )
        assertTrue(prompt.contains("[Multi-Turn Refinement Rules]"))
        assertTrue(prompt.contains("[Memory & Knowledge Graph Rules]"))
        assertTrue(prompt.contains("[Grounded Citation Rules]"))
        assertFalse(prompt.contains("[Tool Routing Policy]"))
        assertFalse(prompt.contains("[Convergence Rules]"))
    }

    @Test
    fun customPromptProfileValues_arePreservedWhenConfigured() {
        val config = KnowledgeIndexingConfig(
            qaSystemPrompt = "Custom global instructions",
            qaPromptProfiles = mapOf(
                AskEmrePromptProfile.RESEARCH to "Custom research instructions"
            )
        )

        assertEquals("Custom global instructions", config.promptFor(AskEmrePromptProfile.GLOBAL_INSTRUCTIONS))
        assertEquals("Custom research instructions", config.promptFor(AskEmrePromptProfile.RESEARCH))
        assertEquals("", config.promptFor(AskEmrePromptProfile.FILE_ANALYSIS))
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
