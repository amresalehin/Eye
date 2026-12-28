package com.amresalehin.emre.files.explorer

import com.amresalehin.emre.ai.speech.SpeechTranscriptRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioTranscriptionHelperTest {

    @Test
    fun isTranscribableAudioFile_detectsSupportedExtensionsAndMimeTypes() {
        val supported = listOf(
            "memo.m4a",
            "lecture.MP3",
            "recording.wav",
            "whatsapp_note.opus",
            "voice.ogg",
            "studio.flac",
            "clip.aac",
            "call.amr",
            "field.3gp"
        )
        supported.forEach { name ->
            assertTrue("Expected $name to be transcribable", AudioTranscriptionHelper.isTranscribableAudioFile(name))
        }

        assertTrue(
            AudioTranscriptionHelper.isTranscribableAudioFile(
                fileName = "blob_without_ext",
                extension = "",
                mimeType = "audio/mp4"
            )
        )

        assertFalse(AudioTranscriptionHelper.isTranscribableAudioFile("document.pdf", "pdf", "application/pdf"))
        assertFalse(AudioTranscriptionHelper.isTranscribableAudioFile("photo.jpg", "jpg", "image/jpeg"))
        assertFalse(AudioTranscriptionHelper.isTranscribableAudioFile("notes.txt", "txt", "text/plain"))
    }

    @Test
    fun parseTimestampedLines_parsesMinuteSecondHourAndPlainLines() {
        val raw = """
            [00:05] Hello from the voice memo.
            [01:23] Follow up on the clinic schedule.
            [1:02:10] Final reminder for tomorrow.
            Plain untimed note line
        """.trimIndent()

        val lines = AudioTranscriptionHelper.parseTimestampedLines(raw)
        assertEquals(4, lines.size)

        assertEquals("00:05", lines[0].timestampLabel)
        assertEquals(5_000L, lines[0].timestampMs)
        assertEquals("Hello from the voice memo.", lines[0].text)

        assertEquals("01:23", lines[1].timestampLabel)
        assertEquals(83_000L, lines[1].timestampMs)

        assertEquals("1:02:10", lines[2].timestampLabel)
        assertEquals(3_730_000L, lines[2].timestampMs)

        assertNull(lines[3].timestampLabel)
        assertNull(lines[3].timestampMs)
        assertEquals("Plain untimed note line", lines[3].text)
    }

    @Test
    fun findCachedTranscript_matchesSourceOrAudioPath() {
        val recA = SpeechTranscriptRecord(
            id = "rec-a",
            title = "Voice Memo 1",
            text = "Buy coffee beans",
            sourcePath = "/storage/emulated/0/Recordings/memo1.m4a",
            audioPath = "/data/user/0/app/files/speech_audio/rec-a.m4a",
            engineUsed = "Whisper Local"
        )
        val recB = SpeechTranscriptRecord(
            id = "rec-b",
            title = "Blank",
            text = "   ",
            sourcePath = "/storage/emulated/0/Recordings/blank.m4a"
        )
        val records = listOf(recA, recB)

        val bySource = AudioTranscriptionHelper.findCachedTranscript(
            records = records,
            filePath = "file:///storage/emulated/0/Recordings/memo1.m4a"
        )
        assertNotNull(bySource)
        assertSame(recA, bySource)

        val byAudio = AudioTranscriptionHelper.findCachedTranscript(
            records = records,
            filePath = "/data/user/0/app/files/speech_audio/rec-a.m4a"
        )
        assertSame(recA, byAudio)

        assertNull(
            AudioTranscriptionHelper.findCachedTranscript(
                records = records,
                filePath = "/storage/emulated/0/Recordings/blank.m4a"
            )
        )
        assertNull(
            AudioTranscriptionHelper.findCachedTranscript(
                records = records,
                filePath = "/storage/emulated/0/Recordings/missing.m4a"
            )
        )
    }

    @Test
    fun formatSummaryAndSuggestedFilenames() {
        assertEquals(
            "4 words · Whisper Local · Cached",
            AudioTranscriptionHelper.formatTranscriptSummary(
                text = "One two three four",
                engineUsed = "Whisper Local",
                fromCache = true
            )
        )
        assertEquals(
            "1 word · Indic-Transcribe Local",
            AudioTranscriptionHelper.formatTranscriptSummary(
                text = "Hello",
                engineUsed = "Indic-Transcribe Local",
                fromCache = false
            )
        )
        assertEquals("lecture_01_transcript.txt", AudioTranscriptionHelper.suggestedTxtFileName("lecture_01.m4a"))
        assertEquals("lecture_01.srt", AudioTranscriptionHelper.suggestedSrtFileName("lecture_01.m4a"))
    }
}
