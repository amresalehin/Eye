package com.amresalehin.emregallery.ai.chat

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.core.preferences.galleryDataStore
import com.amresalehin.emregallery.core.preferences.AiFeatureSlot
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.amresalehin.emregallery.ai.client.*
import com.amresalehin.emregallery.ai.settings.*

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

    @Test
    fun featureSlotsResolveIndependentlyAndCleanUpOnDelete() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            context.galleryDataStore.edit { it.clear() }
            val manager = AiPreferencesManager(context)

            val defaultId = manager.saveProviderConfig("new", "Default Cloud", "https://api.default.test/v1", "sk-default", "model-default")
            val bookmarkId = manager.saveProviderConfig("new", "Fast Model", "https://api.fast.test/v1", "sk-fast", "model-fast")
            manager.selectProvider(defaultId)

            // Unassigned slots fall back to the active default provider.
            assertEquals(defaultId, manager.currentConfigFor(AiFeatureSlot.ASK_EMRE).providerId)
            assertEquals(defaultId, manager.currentConfigFor(AiFeatureSlot.BOOKMARKS).providerId)

            // Assigning BOOKMARKS does not alter ASK_EMRE or the global default.
            manager.setFeatureProvider(AiFeatureSlot.BOOKMARKS, bookmarkId)
            assertEquals(bookmarkId, manager.currentConfigFor(AiFeatureSlot.BOOKMARKS).providerId)
            assertEquals("model-fast", manager.currentConfigFor(AiFeatureSlot.BOOKMARKS).modelId)
            assertEquals(defaultId, manager.currentConfigFor(AiFeatureSlot.ASK_EMRE).providerId)

            // Deleting the assigned provider automatically clears the slot assignment and falls back.
            manager.deleteProvider(bookmarkId)
            assertFalse(manager.featureAssignments.first().containsKey(AiFeatureSlot.BOOKMARKS))
            assertEquals(defaultId, manager.currentConfigFor(AiFeatureSlot.BOOKMARKS).providerId)

            context.galleryDataStore.edit { it.clear() }
        }
    }
}
