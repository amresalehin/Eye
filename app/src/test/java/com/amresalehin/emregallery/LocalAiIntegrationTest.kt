package com.amresalehin.emregallery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.ai.LocalAiModelManager
import com.amresalehin.emregallery.ai.LocalLlamaVlmEngine
import com.amresalehin.emregallery.ai.LocalVlmPromptStyle
import com.amresalehin.emregallery.ai.LocalVlmRegistry
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.data.preferences.AiProviderProfile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalAiIntegrationTest {

    @Test
    fun builtInLocalCatalogHasValidUniqueSpecsAndDirectHuggingFaceUrls() {
        val specs = LocalVlmRegistry.builtInModels
        assertEquals(3, specs.size)
        assertEquals(specs.size, specs.map { it.id }.distinct().size)

        val qwen35 = specs.first { it.id == "local_qwen35_2b" }
        assertEquals("Qwen 3.5 2B", qwen35.displayName)
        assertEquals(LocalVlmPromptStyle.CHATML_QWEN35_NO_THINK, qwen35.promptStyle)

        specs.forEach { spec ->
            assertTrue(spec.modelUrl.startsWith("https://huggingface.co/"))
            assertTrue(spec.modelUrl.contains("/resolve/main/"))
            assertTrue(spec.modelUrl.endsWith(".gguf"))
            assertTrue(spec.mmprojUrl.startsWith("https://huggingface.co/"))
            assertTrue(spec.mmprojUrl.contains("/resolve/main/"))
            assertTrue(spec.mmprojUrl.endsWith(".gguf"))
            assertTrue(LocalVlmRegistry.isLocalBaseUrl(spec.providerBaseUrl))
            assertEquals(spec.id, LocalVlmRegistry.extractModelIdFromBaseUrl(spec.providerBaseUrl))
        }
    }

    @Test
    fun localProviderProfileAndAiConfigRequireNoApiKey() {
        val qwen = LocalVlmRegistry.builtInModels.first { it.id == "local_qwen35_2b" }
        val profile = AiProviderProfile(
            id = qwen.id,
            name = LocalVlmRegistry.LOCAL_PROVIDER_DISPLAY_NAME,
            baseUrl = qwen.providerBaseUrl,
            apiKey = "",
            modelId = qwen.providerModelLabel
        )
        assertTrue(profile.isLocalModel)
        assertTrue(profile.isConfigured)

        val config = AiConfig(
            enabled = true,
            baseUrl = qwen.providerBaseUrl,
            apiKey = "",
            modelId = qwen.providerModelLabel,
            providerId = qwen.id,
            providerName = LocalVlmRegistry.LOCAL_PROVIDER_DISPLAY_NAME
        )
        assertTrue(config.isLocalModel)
        assertTrue(config.hasCredentials)
        assertTrue(config.isConfigured)
        assertFalse(config.hasApiKey)
        assertEquals("On-Device", config.endpointHost)
    }

    @Test
    fun preferencesManagerUpsertAndRemoveLocalModelProviderWorksWithoutApiKey() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AiPreferencesManager(context)
        val qwen = LocalVlmRegistry.builtInModels.first { it.id == "local_qwen35_2b" }

        try {
            prefs.upsertLocalModelProvider(qwen, selectIfNoConfiguredProvider = true)

            val cfg = prefs.aiConfig.first()
            assertEquals(qwen.id, cfg.providerId)
            assertEquals("Qwen 3.5 2B", cfg.providerName)
            assertEquals("On-Device · Q4_K_M", cfg.modelId)
            assertTrue(cfg.isLocalModel)
            assertTrue(cfg.isConfigured)
        } finally {
            prefs.removeLocalModelProvider(qwen.id)
        }
        val providersAfter = prefs.providers.first()
        assertFalse(providersAfter.any { it.id == qwen.id })
    }

    @Test
    fun promptFormattingPlacesMediaMarkerInsideUserTurnAndDisablesQwen35Thinking() {
        val qwen35Prompt = LocalLlamaVlmEngine.formatPromptForStyle(
            prompt = "Describe this photo.",
            hasImage = true,
            style = LocalVlmPromptStyle.CHATML_QWEN35_NO_THINK
        )
        assertTrue(qwen35Prompt.startsWith("<|im_start|>user\n<__media__>\n"))
        assertTrue(qwen35Prompt.endsWith("<|im_start|>assistant\n<think>\n\n</think>\n"))

        val smolPrompt = LocalLlamaVlmEngine.formatPromptForStyle(
            prompt = "Describe this photo.",
            hasImage = true,
            style = LocalVlmPromptStyle.CHATML_SMOLVLM
        )
        assertTrue(smolPrompt.startsWith("<|im_start|>User:<__media__>"))
        assertTrue(smolPrompt.endsWith("<end_of_utterance>\nAssistant:"))

        val textOnly = LocalLlamaVlmEngine.formatPromptForStyle(
            prompt = "Reply OK",
            hasImage = false,
            style = LocalVlmPromptStyle.CHATML_QWEN25_VL
        )
        assertFalse(textOnly.contains("<__media__>"))
    }

    @Test
    fun extractJsonObjectStripsThinkingBlocksBeforeParsing() {
        val client = CustomAiClient()
        val raw = """
            <think>
            Let me inspect the image carefully.
            </think>
            ```json
            {"title":"Sunset Beach","description":"Golden sky over waves.","tags":["Sunset","Beach"],"collections":["Travel"]}
            ```
        """.trimIndent()
        val obj = client.extractJsonObject(raw)
        assertEquals("Sunset Beach", obj.getString("title"))
        assertEquals("Golden sky over waves.", obj.getString("description"))
    }

    @Test
    fun ggufValidatorChecksMagicHeaderAndMinimumLength() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val validFile = File(context.cacheDir, "test_valid.gguf")
        val badHeaderFile = File(context.cacheDir, "test_bad_header.gguf")
        val smallFile = File(context.cacheDir, "test_small.gguf")
        try {
            FileOutputStream(validFile).use { out ->
                out.write(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
                out.write(ByteArray(1_050_000))
            }
            FileOutputStream(badHeaderFile).use { out ->
                out.write("HTML_ERROR_PAGE".toByteArray())
                out.write(ByteArray(1_050_000))
            }
            FileOutputStream(smallFile).use { out ->
                out.write(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))
            }

            assertTrue(LocalAiModelManager.isValidGgufFile(validFile))
            assertFalse(LocalAiModelManager.isValidGgufFile(badHeaderFile))
            assertFalse(LocalAiModelManager.isValidGgufFile(smallFile))
        } finally {
            validFile.delete()
            badHeaderFile.delete()
            smallFile.delete()
        }
    }

    @Test
    fun deletingEveryProviderDoesNotResurrectTheLegacyOne() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AiPreferencesManager(context)
        val id = prefs.saveProviderConfig("new", "Cloud", "https://api.example.com/v1", "sk-test", "model-x")
        assertTrue(prefs.providers.first().any { it.id == id })

        prefs.deleteProvider(id)

        // The legacy single-provider keys still hold "sk-test"; they must not bring it back.
        assertTrue(prefs.providers.first().isEmpty())
    }

    @Test
    fun localProviderCanBeSavedWithoutApiKey() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = AiPreferencesManager(context)
        val qwen = LocalVlmRegistry.builtInModels.first { it.id == "local_qwen35_2b" }
        val savedId = prefs.saveProviderConfig(
            qwen.id,
            qwen.displayName,
            qwen.providerBaseUrl,
            "",
            qwen.providerModelLabel
        )

        // Local provider IDs must remain aligned with the model registry's stable ID.
        assertEquals(qwen.id, savedId)
        assertTrue(prefs.providers.first().any {
            it.id == savedId &&
                it.baseUrl == qwen.providerBaseUrl &&
                it.isLocalModel
        })
    }

    @Test
    fun extractJsonObjectSalvagesTokenTruncatedOutput() {
        val obj = CustomAiClient().extractJsonObject(
            """{"title":"Beach","description":"Golden light","tags":["Sunset","Sea","Tot"""
        )
        assertEquals("Beach", obj.getString("title"))
        assertEquals(2, obj.getJSONArray("tags").length())
    }
}
