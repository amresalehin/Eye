package com.amresalehin.emregallery.intelligence.speech

import android.speech.SpeechRecognizer
import com.amresalehin.emregallery.core.ui.speechErrorMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidLiveSpeechEngineTest {

    @Test
    fun `SpeechEngineMode resolves device mode cleanly`() {
        assertEquals(SpeechEngineMode.DEVICE, SpeechEngineMode.fromId("device"))
        assertEquals(SpeechEngineMode.AUTO, SpeechEngineMode.fromId("auto"))
        assertEquals(SpeechEngineMode.LOCAL, SpeechEngineMode.fromId("local"))
        assertEquals(SpeechEngineMode.CLOUD, SpeechEngineMode.fromId("cloud"))
        assertEquals(SpeechEngineMode.AUTO, SpeechEngineMode.fromId("unknown"))
    }

    @Test
    fun `parsedBiasingStrings splits trims deduplicates and caps entries`() {
        val cfg = SpeechToTextConfig(
            biasingPhrases = "Emre Gallery, Conformer,\nExifTool; Emre Gallery,  ,  Kolkata "
        )
        assertEquals(
            listOf("Emre Gallery", "Conformer", "ExifTool", "Kolkata"),
            cfg.parsedBiasingStrings()
        )
    }

    @Test
    fun `mergeTranscriptSegments appends non-duplicate partial text`() {
        val merged = AndroidLiveSpeechEngine.mergeTranscriptSegments(
            segments = listOf("Hello world.", "How are you?"),
            partial = "Testing live captions"
        )
        assertEquals("Hello world. How are you? Testing live captions", merged)

        val deduped = AndroidLiveSpeechEngine.mergeTranscriptSegments(
            segments = listOf("Hello world."),
            partial = "hello world."
        )
        assertEquals("Hello world.", deduped)
    }

    @Test
    fun `matchesLocale matches exact tag and language prefix`() {
        val installed = listOf("en-US", "hi-IN", "bn_BD")
        assertTrue(AndroidLiveSpeechEngine.matchesLocale(installed, "en-US"))
        assertTrue(AndroidLiveSpeechEngine.matchesLocale(installed, "en-GB"))
        assertTrue(AndroidLiveSpeechEngine.matchesLocale(installed, "bn-IN"))
        assertFalse(AndroidLiveSpeechEngine.matchesLocale(installed, "ja-JP"))
    }

    @Test
    fun `speechErrorMessage handles offline language pack errors`() {
        assertEquals(
            "Offline language pack not downloaded",
            speechErrorMessage(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        )
        assertEquals(
            "Selected language is not supported on-device",
            speechErrorMessage(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        )
    }
}
