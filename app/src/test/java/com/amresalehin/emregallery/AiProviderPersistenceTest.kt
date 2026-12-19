package com.amresalehin.emregallery

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.galleryDataStore
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiProviderPersistenceTest {

    @Test
    fun deletingEveryProviderDoesNotResurrectLegacyCredentials() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            context.galleryDataStore.edit { it.clear() }
            val manager = AiPreferencesManager(context)
            val id = manager.saveProviderConfig("new", "Cloud", "https://api.example.com/v1", "sk-test", "model-x")
            assertTrue(manager.providers.first().any { it.id == id })
            manager.deleteProvider(id)
            assertTrue(manager.providers.first().isEmpty())
            context.galleryDataStore.edit { it.clear() }
        }
    }

    @Test
    fun retiredLocalVlmProfilesAreIgnored() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            context.galleryDataStore.edit { prefs ->
                prefs.clear()
                prefs[stringPreferencesKey("ai_provider_profiles_json")] =
                    """[{"id":"local_qwen35_2b","name":"Qwen 3.5 2B","baseUrl":"local://local_qwen35_2b","apiKey":"","modelId":"Qwen 3.5 2B"}]"""
                prefs[stringPreferencesKey("ai_active_provider_profile_id")] = "local_qwen35_2b"
            }
            val manager = AiPreferencesManager(context)
            assertTrue(manager.providers.first().isEmpty())
            assertFalse(manager.aiConfig.first().hasCredentials)
            context.galleryDataStore.edit { it.clear() }
        }
    }

    @Test
    fun extractJsonObjectRemovesReasoningBlocks() {
        val raw = """
            <think>
            Let me inspect the response carefully.
            </think>
            ```json
            {"title":"Sunset Beach","description":"Golden sky over waves.","tags":["Sunset","Beach"],"collections":["Travel"]}
            ```
        """.trimIndent()
        val obj = CustomAiClient().extractJsonObject(raw)
        assertEquals("Sunset Beach", obj.getString("title"))
        assertEquals("Golden sky over waves.", obj.getString("description"))
    }

    @Test
    fun extractJsonObjectRepairsTokenTruncatedOutput() {
        val obj = CustomAiClient().extractJsonObject(
            """{"title":"Beach","description":"Golden light","tags":["Sunset","Sea","Tot"""
        )
        assertEquals("Beach", obj.getString("title"))
        assertEquals(2, obj.getJSONArray("tags").length())
    }
}
