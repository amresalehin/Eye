package com.amresalehin.emregallery.ai.chat

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.core.preferences.galleryDataStore
import com.amresalehin.emregallery.core.preferences.AiConfig
import com.amresalehin.emregallery.core.preferences.AiPreferencesManager
import com.amresalehin.emregallery.ai.ocr.vlm.AiOcrEnricher
import com.amresalehin.emregallery.ai.rag.AskEmrePromptProfile
import com.amresalehin.emregallery.ai.rag.KnowledgeIndexingSettings
import com.amresalehin.emregallery.ai.rag.VaultGroundedQaEngine
import com.amresalehin.emregallery.bookmarks.WebClipperEngine
import com.amresalehin.emregallery.bookmarks.WebClipperSettings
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
class AiTransparencyAndControlsTest {

    @Test
    fun mediaAnalysisPrompt_respectsMetadataPrivacyToggles() {
        val client = CustomAiClient()
        val sampleMeta = AiPromptMediaMetadata(
            fileName = "secret.jpg",
            localPath = "/storage/emulated/0/Private/secret.jpg",
            dateTime = "2026-12-22 18:00:00 IST",
            location = "22.526000, 88.364000",
            people = listOf("Alice", "Bob")
        )

        val strippedAll = client.buildAnalysisPrompt(
            template = AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE,
            mediaMetadata = sampleMeta,
            includeMetadataContext = false
        )
        assertFalse(strippedAll.contains("Media metadata context"))
        assertFalse(strippedAll.contains("secret.jpg"))
        assertFalse(strippedAll.contains("22.526000"))
        assertFalse(strippedAll.contains("Alice"))

        val strippedLocationAndPeople = client.buildAnalysisPrompt(
            template = AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE,
            mediaMetadata = sampleMeta,
            includeMetadataContext = true,
            includeFileName = true,
            includeLocalPath = false,
            includeDateTime = true,
            includeLocation = false,
            includePeople = false
        )
        assertTrue(strippedLocationAndPeople.contains("File Name - secret.jpg"))
        assertFalse(strippedLocationAndPeople.contains("Local Path -"))
        assertTrue(strippedLocationAndPeople.contains("Date and Time - 2026-12-22"))
        assertFalse(strippedLocationAndPeople.contains("Location -"))
        assertFalse(strippedLocationAndPeople.contains("People -"))
    }

    @Test
    fun protocolOverride_overridesUrlHeuristics() {
        val client = CustomAiClient()
        assertEquals(
            ProtocolAdapterKind.ANTHROPIC_NATIVE,
            client.selectAdapter("https://custom-proxy.example.com/v1", "anthropic").kind
        )
        assertEquals(
            ProtocolAdapterKind.GEMINI_NATIVE,
            client.selectAdapter("https://custom-proxy.example.com/v1", "gemini").kind
        )
        assertEquals(
            ProtocolAdapterKind.OPENAI_COMPATIBLE,
            client.selectAdapter("https://generativelanguage.googleapis.com/v1beta", "openai").kind
        )
    }

    @Test
    fun customHeadersParser_supportsKeyValueLinesAndJson() {
        val fromLines = CustomAiClient.parseCustomHeaders(
            "HTTP-Referer: https://emre.app\nX-Title: Emre"
        )
        assertEquals("https://emre.app", fromLines["HTTP-Referer"])
        assertEquals("Emre", fromLines["X-Title"])

        val fromJson = CustomAiClient.parseCustomHeaders(
            """{"X-Api-Proxy":"token-123","X-Region":"in"}"""
        )
        assertEquals("token-123", fromJson["X-Api-Proxy"])
        assertEquals("in", fromJson["X-Region"])
    }

    @Test
    fun bookmarkPreview_reflectsCustomSystemPromptAndExistingTagsToggle() {
        val settings = WebClipperSettings(
            aiEnrichmentSystemPrompt = "Custom bookmark system instruction.",
            aiEnrichmentIncludeExistingTags = false,
            aiEnrichmentMaxTags = 4
        )
        val (sys, user) = WebClipperEngine.previewAiEnrichmentRequest(settings)
        assertEquals("Custom bookmark system instruction.", sys)
        assertFalse(user.contains("Prefer reusing relevant existing tags"))
        assertFalse(user.contains("Return no more than"))
    }

    @Test
    fun ocrPreview_includesSchemaAndCustomInstructions() {
        val defaultPreview = AiOcrEnricher.previewEnrichmentPrompt(AiOcrEnricher.DEFAULT_ENRICHMENT_INSTRUCTIONS)
        assertTrue(defaultPreview.contains("Fix the raw OCR text."))
        assertTrue(defaultPreview.contains("\"clean_text\":\"fixed text\""))
        assertFalse(defaultPreview.contains("has_meaningful_text"))
        assertTrue(defaultPreview.contains("RAW OCR TEXT:"))

        val customPreview = AiOcrEnricher.previewEnrichmentPrompt("Keep medical abbreviations intact.")
        assertTrue(customPreview.contains("Keep medical abbreviations intact."))
        assertTrue(customPreview.contains("RAW OCR TEXT:"))
    }

    @Test
    fun preferencesPersistProtocolHeadersPrivacyAndRequestParams() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.galleryDataStore.edit { it.clear() }
        val manager = AiPreferencesManager(context)

        val id = manager.saveProviderConfig(
            providerId = "__new__",
            name = "Proxy",
            baseUrl = "https://proxy.example.com/v1",
            apiKey = "sk-proxy",
            modelId = "claude-sonnet",
            protocolOverride = "anthropic",
            customHeadersJson = "X-Proxy-Key: abc"
        )
        manager.selectProvider(id)
        manager.setMediaAnalysisPrivacy(
            includeMetadataContext = true,
            includeFileName = true,
            includeLocalPath = false,
            includeDateTime = false,
            includeLocation = false,
            includePeople = false
        )
        manager.setMediaAnalysisRequestParams(
            temperature = 0.7f,
            maxTokens = 2048,
            timeoutSec = 90,
            forceJsonMode = false,
            imageMaxDimension = 768,
            imageJpegQuality = 75
        )

        val cfg = manager.aiConfig.first()
        assertEquals("anthropic", cfg.protocolOverride)
        assertEquals("X-Proxy-Key: abc", cfg.customHeadersJson)
        assertTrue(cfg.includeMetadataContext)
        assertTrue(cfg.includeFileNameInPrompt)
        assertFalse(cfg.includeLocalPathInPrompt)
        assertFalse(cfg.includeLocationInPrompt)
        assertFalse(cfg.includePeopleInPrompt)
        assertEquals(0.7f, cfg.analysisTemperature, 0.001f)
        assertEquals(2048, cfg.analysisMaxTokens)
        assertEquals(90, cfg.analysisRequestTimeoutSec)
        assertFalse(cfg.analysisForceJsonMode)
        assertEquals(768, cfg.analysisImageMaxDimension)
        assertEquals(75, cfg.analysisImageJpegQuality)

        manager.setAnalysisSystemPrompt("You are a strict forensic photo cataloger.")
        manager.setAnalysisFinalPromptOverride("Custom prompt for <image_file_name.jpg>")
        val cfgWithOverrides = manager.aiConfig.first()
        assertEquals("You are a strict forensic photo cataloger.", cfgWithOverrides.analysisSystemPrompt)
        assertEquals("Custom prompt for <image_file_name.jpg>", cfgWithOverrides.analysisFinalPromptOverride)

        context.galleryDataStore.edit { it.clear() }
        Unit // JUnit 4 test methods must return void/Unit.
    }

    @Test
    fun editableFinalPromptOverrides_resolvePlaceholdersAcrossFeatures() {
        // 1. Media analysis final prompt override resolves metadata placeholders
        val client = CustomAiClient()
        val mediaPrompt = client.buildAnalysisPrompt(
            template = AiConfig.DEFAULT_ANALYSIS_PROMPT_TEMPLATE,
            mediaMetadata = AiPromptMediaMetadata(fileName = "scan_01.jpg", location = "22.52, 88.36"),
            finalPromptOverride = "Inspect <image_file_name.jpg> at <latitude, longitude (if GPS EXIF exists)>"
        )
        assertEquals("Inspect scan_01.jpg at 22.52, 88.36", mediaPrompt)

        // 2. Bookmarks final prompt override resolves title/excerpt placeholders
        val bookmarkSettings = WebClipperSettings(
            aiEnrichmentSystemPrompt = "Bookmark system override",
            aiEnrichmentFinalPromptOverride = "Summarize <Webpage Title>: <Cleaned webpage excerpt up to 3500 chars>"
        )
        val (bmSys, bmPreviewUser) = WebClipperEngine.previewAiEnrichmentRequest(bookmarkSettings)
        assertEquals("Bookmark system override", bmSys)
        assertEquals(bookmarkSettings.aiEnrichmentFinalPromptOverride, bmPreviewUser)
        val bmResolved = WebClipperEngine.resolveBookmarkFinalPrompt(
            override = bookmarkSettings.aiEnrichmentFinalPromptOverride,
            title = "Kotlin Coroutines",
            excerpt = "Structured concurrency guide"
        )
        assertEquals("Summarize Kotlin Coroutines: Structured concurrency guide", bmResolved)

        // 3. OCR final prompt override resolves raw OCR text placeholder
        val ocrResolved = AiOcrEnricher.buildEnrichmentPrompt(
            rawOcrText = "Total: Rs 450",
            finalPromptOverride = "Clean text only:\n<Raw OCR text extracted from the image (up to 6000 chars)>"
        )
        assertEquals("Clean text only:\nTotal: Rs 450", ocrResolved)

        // 4. Ask Emre final system prompt override persists and overrides assembled system prompt
        val context = ApplicationProvider.getApplicationContext<Context>()
        KnowledgeIndexingSettings.saveFinalSystemPromptOverride(context, "Custom final Ask Emre system prompt.")
        val loaded = KnowledgeIndexingSettings.load(context)
        assertEquals("Custom final Ask Emre system prompt.", loaded.qaFinalSystemPromptOverride)
        val built = VaultGroundedQaEngine.buildAskEmreSystemPrompt(
            tuning = loaded,
            taskProfile = AskEmrePromptProfile.GENERAL_CHAT
        )
        assertEquals("Custom final Ask Emre system prompt.", built)
        KnowledgeIndexingSettings.resetFinalSystemPromptOverride(context)
    }
}
