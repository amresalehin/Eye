package com.amresalehin.emregallery.intelligence.speech

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeDocument
import com.amresalehin.emregallery.intelligence.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.intelligence.semantic.SemanticIndexingSettings
import com.amresalehin.emregallery.pkm.vault.KnowledgeIndexingSettings
import com.amresalehin.emregallery.pkm.vault.KnowledgeUri
import com.amresalehin.emregallery.pkm.vault.UnifiedKnowledgeIndexer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SpeechIndexingWiringTest {

    @Test
    fun indexSingleFileOutcome_recordsFailureWhenAudioTranscriptionFailsAndBypassesVaultFilter() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prevSpeech = SpeechToTextSettings.load(ctx)
        val profile = SemanticIndexingSettings.getSelectedProfile(ctx)
        val store = MediaKnowledgeStore.getInstance(ctx)
        val tempAudio = File(ctx.cacheDir, "speech_wiring_test_${System.nanoTime()}.mp3")
        try {
            tempAudio.writeBytes(ByteArray(128) { 1 })
            // Force LOCAL mode with no model installed so transcription returns a clear error
            SpeechToTextSettings.setEngineMode(ctx, SpeechEngineMode.LOCAL)
            // Exclude audio extensions from Knowledge Vault settings to verify forceAudioTranscription overrides it
            KnowledgeIndexingSettings.saveIndexingTuning(
                context = ctx,
                maxFileSizeMb = 1,
                maxChunksPerFile = 16,
                maxFilesPerPass = 50,
                extraExcludedFoldersRaw = "",
                extensionsRaw = "md, txt"
            )

            val outcome = UnifiedKnowledgeIndexer.indexSingleFileOutcome(
                context = ctx,
                file = tempAudio,
                isVaultRoot = false,
                forceAudioTranscription = true,
                rescanAll = true
            )
            assertEquals(
                "Failed audio transcription must return FAILED instead of SKIPPED_UNCHANGED",
                UnifiedKnowledgeIndexer.FileIndexOutcome.FAILED,
                outcome
            )
            val failedHashes = store.getFailedHashes(profile.knowledgeModelId)
            assertTrue(
                "Failed audio URI must be recorded in MediaKnowledgeStore for Retry",
                KnowledgeUri.forFile(tempAudio.absolutePath) in failedHashes
            )
        } finally {
            tempAudio.delete()
            SpeechToTextSettings.setEngineMode(ctx, prevSpeech.engineMode)
            KnowledgeIndexingSettings.resetIndexingTuning(ctx)
            store.clearFailuresForModel(profile.knowledgeModelId)
        }
    }

    @Test
    fun speechTranscriptStore_syncFromIndexedAudioImportsActiveProfileTranscript() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        SpeechTranscriptStore.clearAll(ctx)
        val profile = SemanticIndexingSettings.getSelectedProfile(ctx)
        val store = MediaKnowledgeStore.getInstance(ctx)
        val tempAudio = File(ctx.cacheDir, "synced_lecture_${System.nanoTime()}.m4a")
        try {
            tempAudio.writeBytes(ByteArray(64) { 2 })
            val uri = KnowledgeUri.forFile(tempAudio.absolutePath)
            val text = "[00:00] Welcome to Constitutional Law lecture on Sarkaria Commission."
            store.saveDocumentWithEmbeddings(
                doc = MediaKnowledgeDocument(
                    mediaUri = uri,
                    fullText = text,
                    chunks = listOf(text),
                    contentHash = "hash-synced-audio",
                    title = "Constitutional Law Lecture"
                ),
                chunkEmbeddings = listOf(FloatArray(4) { 0.5f }),
                modelId = profile.knowledgeModelId,
                fileFingerprint = "fp-audio-1"
            )

            val imported = SpeechTranscriptStore.syncFromIndexedAudio(ctx)
            assertEquals(1, imported)
            val records = SpeechTranscriptStore.current(ctx)
            assertEquals(1, records.size)
            assertEquals("Constitutional Law Lecture", records[0].title)
            assertEquals(SpeechTranscriptRecord.SOURCE_INDEXED, records[0].resolvedSourceKind())
        } finally {
            tempAudio.delete()
            SpeechTranscriptStore.clearAll(ctx)
        }
    }
}
