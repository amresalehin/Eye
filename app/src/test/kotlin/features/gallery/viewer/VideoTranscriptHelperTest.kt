package com.amresalehin.emre.gallery.viewer

import com.amresalehin.emre.ai.speech.SpeechTranscriptRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoTranscriptHelperTest {

    @Test
    fun parseTimestampMillis_parsesMinutesAndHoursAndRejectsInvalid() {
        assertEquals(0L, VideoTranscriptHelper.parseTimestampMillis("00:00"))
        assertEquals(75_000L, VideoTranscriptHelper.parseTimestampMillis("01:15"))
        assertEquals(3_665_000L, VideoTranscriptHelper.parseTimestampMillis("1:01:05"))
        assertNull(VideoTranscriptHelper.parseTimestampMillis("01:60"))
        assertNull(VideoTranscriptHelper.parseTimestampMillis("bad"))
        assertNull(VideoTranscriptHelper.parseTimestampMillis("1:2:3:4"))
    }

    @Test
    fun parseTranscriptLines_parsesTimedAndPlainLines() {
        val raw = """
            [00:00] Welcome to the demo.
            [00:14] Here is the second point.
            Untimed note line.
            
            [01:02:03] Final wrap-up.
        """.trimIndent()

        val lines = VideoTranscriptHelper.parseTranscriptLines(raw)
        assertEquals(4, lines.size)

        assertEquals("00:00", lines[0].timestampLabel)
        assertEquals(0L, lines[0].timestampMs)
        assertEquals("Welcome to the demo.", lines[0].text)

        assertEquals("00:14", lines[1].timestampLabel)
        assertEquals(14_000L, lines[1].timestampMs)
        assertEquals("Here is the second point.", lines[1].text)

        assertNull(lines[2].timestampLabel)
        assertNull(lines[2].timestampMs)
        assertEquals("Untimed note line.", lines[2].text)

        assertEquals("01:02:03", lines[3].timestampLabel)
        assertEquals(3_723_000L, lines[3].timestampMs)
        assertEquals("Final wrap-up.", lines[3].text)
    }

    @Test
    fun findMatchingTranscriptRecord_matchesByUriOrLocalPath() {
        val recByUri = SpeechTranscriptRecord(
            id = "1",
            title = "Clip A",
            text = "Hello",
            sourcePath = "content://media/external/video/media/42"
        )
        val recByPath = SpeechTranscriptRecord(
            id = "2",
            title = "Clip B",
            text = "World",
            sourcePath = "/storage/emulated/0/Movies/clip_b.mp4"
        )
        val records = listOf(recByUri, recByPath)

        assertEquals(
            "1",
            VideoTranscriptHelper.findMatchingTranscriptRecord(
                records = records,
                mediaUri = "content://media/external/video/media/42",
                resolvedPath = null
            )?.id
        )
        assertEquals(
            "2",
            VideoTranscriptHelper.findMatchingTranscriptRecord(
                records = records,
                mediaUri = "content://media/external/video/media/99",
                resolvedPath = "/storage/emulated/0/Movies/clip_b.mp4"
            )?.id
        )
        assertNull(
            VideoTranscriptHelper.findMatchingTranscriptRecord(
                records = records,
                mediaUri = "content://media/external/video/media/100",
                resolvedPath = "/storage/emulated/0/Movies/other.mp4"
            )
        )
    }

    @Test
    fun suggestedSrtFileName_andFormatTranscriptMeta() {
        assertEquals("lecture_01.srt", VideoTranscriptHelper.suggestedSrtFileName("lecture_01.mp4"))
        assertEquals("demo.v2.srt", VideoTranscriptHelper.suggestedSrtFileName("demo.v2.mkv"))
        assertEquals("transcript.srt", VideoTranscriptHelper.suggestedSrtFileName("   "))

        assertEquals(
            "Whisper Local · EN · 12 words",
            VideoTranscriptHelper.formatTranscriptMeta("Whisper Local", "en", 12)
        )
        assertEquals(
            "Android On-Device · 1 word",
            VideoTranscriptHelper.formatTranscriptMeta("Android On-Device", "", 1)
        )
    }
}
