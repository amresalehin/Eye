package com.amresalehin.emregallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.ai.AiIndexingSettings
import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.AiPrivacyDecision
import com.amresalehin.emregallery.ai.AiPrivacyGuard
import com.amresalehin.emregallery.ai.BlockCode
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.isLocalEndpoint
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiPrivacyGuardTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private lateinit var client: CustomAiClient

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AiIndexingSettings.setExcludedFolders(context, emptySet())
        server = MockWebServer()
        server.start()
        client = CustomAiClient(OkHttpClient())
    }

    @After
    fun tearDown() {
        AiIndexingSettings.setExcludedFolders(context, emptySet())
        server.shutdown()
    }

    @Test
    fun localEndpointClassifierDistinguishesLanAndCloudUrls() {
        assertTrue(isLocalEndpoint("http://127.0.0.1:11434/v1"))
        assertTrue(isLocalEndpoint("http://localhost:8080/v1"))
        assertTrue(isLocalEndpoint("http://192.168.1.42:1234/v1"))
        assertTrue(isLocalEndpoint("http://10.0.0.5:8000/v1"))
        assertTrue(isLocalEndpoint("http://172.16.4.2:11434/v1"))
        assertTrue(isLocalEndpoint("http://ollama:11434"))
        assertTrue(isLocalEndpoint("http://macbook.local:1234/v1"))

        assertFalse(isLocalEndpoint("https://generativelanguage.googleapis.com/v1beta/openai"))
        assertFalse(isLocalEndpoint("https://openrouter.ai/api/v1"))
        assertFalse(isLocalEndpoint("https://api.groq.com/openai/v1"))
        assertFalse(isLocalEndpoint("https://172.32.0.1/v1"))
    }

    @Test
    fun evaluatePolicyEnforcesStrictLocalLockedHiddenAndExcludedFolders() {
        val strictBlocked = AiPrivacyGuard.evaluatePolicy(
            strictLocalOnly = true,
            endpointUrl = "https://openrouter.ai/api/v1",
            isLockedVault = false,
            isHiddenOrBin = false,
            relativePath = "DCIM/Camera",
            excludedFolders = emptySet()
        )
        assertTrue(strictBlocked is AiPrivacyDecision.Blocked)
        assertEquals(BlockCode.STRICT_LOCAL_ONLY, (strictBlocked as AiPrivacyDecision.Blocked).code)

        val strictLocalAllowed = AiPrivacyGuard.evaluatePolicy(
            strictLocalOnly = true,
            endpointUrl = "http://192.168.1.10:11434/v1",
            isLockedVault = false,
            isHiddenOrBin = false,
            relativePath = "DCIM/Camera",
            excludedFolders = emptySet()
        )
        assertTrue(strictLocalAllowed.isAllowed)

        val lockedBlocked = AiPrivacyGuard.evaluatePolicy(
            strictLocalOnly = false,
            endpointUrl = "https://openrouter.ai/api/v1",
            isLockedVault = true,
            isHiddenOrBin = false,
            relativePath = "Locked",
            excludedFolders = emptySet()
        )
        assertEquals(BlockCode.LOCKED_VAULT, (lockedBlocked as AiPrivacyDecision.Blocked).code)

        val hiddenBlocked = AiPrivacyGuard.evaluatePolicy(
            strictLocalOnly = false,
            endpointUrl = "https://openrouter.ai/api/v1",
            isLockedVault = false,
            isHiddenOrBin = true,
            relativePath = "DCIM/Camera",
            excludedFolders = emptySet()
        )
        assertEquals(BlockCode.HIDDEN_OR_BIN, (hiddenBlocked as AiPrivacyDecision.Blocked).code)

        val excludedSubfolderBlocked = AiPrivacyGuard.evaluatePolicy(
            strictLocalOnly = false,
            endpointUrl = "https://openrouter.ai/api/v1",
            isLockedVault = false,
            isHiddenOrBin = false,
            relativePath = "Pictures/Private/IDs/",
            excludedFolders = setOf("Pictures/Private")
        )
        assertEquals(BlockCode.EXCLUDED_FOLDER, (excludedSubfolderBlocked as AiPrivacyDecision.Blocked).code)
    }

    @Test
    fun customAiClientBlocksLockedVaultFileBeforeAnyNetworkRequest() = runBlocking {
        val vaultDir = File(context.filesDir, "locked_vault").apply { mkdirs() }
        val lockedImage = createTempJpeg(File(vaultDir, "secret_id.jpg"))
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"{}"}}]}"""))
            val config = AiConfig(
                enabled = true,
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                apiKey = "test-key",
                modelId = "vision-model"
            )

            val analyzeResult = client.analyzeImage(context, Uri.fromFile(lockedImage).toString(), config)
            assertTrue(analyzeResult.isFailure)
            assertTrue(analyzeResult.exceptionOrNull()?.message.orEmpty().contains("Locked Folder"))

            val qaResult = client.askAboutImage(context, Uri.fromFile(lockedImage).toString(), "Read this", config)
            assertTrue(qaResult.isFailure)
            assertTrue(qaResult.exceptionOrNull()?.message.orEmpty().contains("Locked Folder"))
            assertEquals("No HTTP requests should be sent for locked vault media", 0, server.requestCount)
        } finally {
            lockedImage.delete()
        }
    }

    @Test
    fun customAiClientBlocksExcludedFolderBeforeAnyNetworkRequest() = runBlocking {
        val sensitiveDir = File(context.cacheDir, "MedicalRecords").apply { mkdirs() }
        val sensitiveImage = createTempJpeg(File(sensitiveDir, "lab_report.jpg"))
        try {
            AiIndexingSettings.addExcludedFolder(context, "MedicalRecords")
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"content":"{}"}}]}"""))
            val config = AiConfig(
                enabled = true,
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                apiKey = "test-key",
                modelId = "vision-model"
            )

            val result = client.analyzeImage(context, Uri.fromFile(sensitiveImage).toString(), config)
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("excluded from cloud AI"))
            assertEquals("No HTTP requests should be sent for excluded folders", 0, server.requestCount)
        } finally {
            sensitiveImage.delete()
            sensitiveDir.delete()
        }
    }

    @Test
    fun semanticSearchBlocksExternalCloudEndpointInStrictLocalOnlyMode() = runBlocking {
        val config = AiConfig(
            enabled = true,
            baseUrl = "https://openrouter.ai/api/v1",
            apiKey = "sk-test",
            modelId = "qwen3-vl-8b",
            strictLocalOnly = true
        )
        val result = client.semanticSearch(
            query = "receipt",
            analyses = listOf(
                AiMediaAnalysis(
                    mediaUri = "content://media/1",
                    title = "Receipt",
                    description = "Coffee receipt",
                    tags = listOf("Receipt"),
                    suggestedCollection = "Receipts"
                )
            ),
            config = config
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("Strict Local-Only"))
    }

    @Test
    fun filterMediaByFoldersExcludesSensitiveFoldersEvenWhenAllFoldersEnabled() {
        val media = listOf(
            "DCIM/Camera",
            "Pictures/Private",
            "Pictures/Private/IDs",
            "Download"
        )
        val filtered = AiIndexingSettings.filterMediaByFolders(
            media = media,
            allFolders = true,
            selectedFolders = emptySet(),
            excludedFolders = setOf("Pictures/Private")
        ) { it }

        assertEquals(listOf("DCIM/Camera", "Download"), filtered)
    }

    private fun createTempJpeg(file: File): File {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bitmap.recycle()
        return file
    }
}
