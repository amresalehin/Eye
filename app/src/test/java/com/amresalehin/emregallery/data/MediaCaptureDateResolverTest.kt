package com.amresalehin.emregallery.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class MediaCaptureDateResolverTest {
    @Test
    fun embeddedCaptureMetadataWinsOverTakeoutAndLocalDates() {
        assertEquals(
            1_640_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(
                1_640_000_000_000L, 1_650_000_000_000L, 1_660_000_000_000L,
                1_700_000_000_000L, 1_710_000_000L, 1_720_000_000L
            )
        )
    }

    @Test
    fun takeoutPhotoTakenTimeWinsOverFilenameAndMediaStoreFallbacks() {
        assertEquals(
            1_650_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(
                null, 1_650_000_000_000L, 1_660_000_000_000L,
                1_700_000_000_000L, 1_710_000_000L, 1_720_000_000L
            )
        )
    }

    @Test
    fun filenameWinsOverMediaStoreDateAndFilesystemTimes() {
        assertEquals(
            1_660_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(
                null, null, 1_660_000_000_000L,
                1_700_000_000_000L, 1_710_000_000L, 1_720_000_000L
            )
        )
    }

    @Test
    fun mediaStoreAndFilesystemTimesRemainOrderedFallbacks() {
        assertEquals(
            1_700_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(null, null, null, 1_700_000_000_000L, 1_710_000_000L, 1_720_000_000L)
        )
        assertEquals(
            1_710_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(null, null, null, 0L, 1_710_000_000L, 1_720_000_000L)
        )
        assertEquals(
            1_720_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(null, null, null, 0L, 0L, 1_720_000_000L)
        )
    }

    @Test
    fun exifOffsetAndSubsecondsAreApplied() {
        val result = MediaCaptureDateResolver.parseExifDateTimeMillis(
            "2022:03:14 10:20:30", "+05:30", "1259"
        )
        assertEquals(
            LocalDateTime.of(2022, 3, 14, 4, 50, 30, 125_000_000)
                .atZone(ZoneId.of("UTC")).toInstant().toEpochMilli(),
            result
        )
    }

    @Test
    fun xmpIsoDateWithTimezoneIsParsed() {
        val result = MediaCaptureDateResolver.parseMetadataDateTimeMillis("2022-03-14T10:20:30.125+05:30")
        assertNotNull(result)
        assertEquals(
            LocalDateTime.of(2022, 3, 14, 4, 50, 30, 125_000_000)
                .atZone(ZoneId.of("UTC")).toInstant().toEpochMilli(),
            result
        )
    }

    @Test
    fun takeoutPhotoTakenTimeIsPreferredToCreationTime() {
        assertEquals(
            1_640_000_000_000L,
            MediaCaptureDateResolver.parseTakeoutTimestampMillis(
                """{"photoTakenTime":{"timestamp":"1640000000"},"creationTime":{"timestamp":"1650000000"}}"""
            )
        )
    }

    @Test
    fun takeoutCreationTimeIsFallbackWhenPhotoTakenTimeIsMissing() {
        assertEquals(
            1_650_000_000_000L,
            MediaCaptureDateResolver.parseTakeoutTimestampMillis(
                """{"creationTime":{"timestamp":"1650000000"}}"""
            )
        )
    }

    @Test
    fun takeoutSidecarCandidatesIncludeGoogleSuffixes() {
        val candidates = MediaCaptureDateResolver.takeoutSidecarNames("IMG_123.jpg")
        assertEquals(true, "IMG_123.jpg.json" in candidates)
        assertEquals(true, "IMG_123.jpg.supplemental-metadata.json" in candidates)
    }

    @Test
    fun filenameParserSupportsCompactDateAndTime() {
        val result = MediaCaptureDateResolver.parseFileNameCaptureTimestamp("IMG_20220314_102030.jpg")
        val expected = LocalDateTime.of(2022, 3, 14, 10, 20, 30)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(expected, result)
    }

    @Test
    fun filenameParserRejectsImpossibleCalendarDates() {
        assertNull(MediaCaptureDateResolver.parseFileNameCaptureTimestamp("IMG_20220231_102030.jpg"))
    }
}
