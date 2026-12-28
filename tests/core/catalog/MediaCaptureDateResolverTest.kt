package com.amresalehin.emregallery.core.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class MediaCaptureDateResolverTest {
    @Test
    fun mediaStoreCaptureDateWinsWithoutReopeningEmbeddedMetadata() {
        assertEquals(
            1_700_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(
                1_640_000_000_000L, 1_650_000_000_000L, 1_660_000_000_000L,
                1_700_000_000_000L, 1_710_000_000L, 1_720_000_000L
            )
        )
    }

    @Test
    fun embeddedCaptureMetadataWinsWhenMediaStoreDateIsMissing() {
        assertEquals(
            1_640_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(
                1_640_000_000_000L, 1_650_000_000_000L, 1_660_000_000_000L,
                0L, 1_710_000_000L, 1_720_000_000L
            )
        )
    }

    @Test
    fun takeoutPhotoTakenTimeWinsOverFilenameAndMediaStoreFallbacks() {
        assertEquals(
            1_650_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(
                null, 1_650_000_000_000L, 1_660_000_000_000L,
                0L, 1_710_000_000L, 1_720_000_000L
            )
        )
    }

    @Test
    fun filenameIsUsedOnlyWhenMetadataAndMediaStoreDateAreMissing() {
        assertEquals(
            1_660_000_000_000L,
            MediaCaptureDateResolver.chooseCaptureTimestampMillis(
                null, null, 1_660_000_000_000L,
                0L, 1_710_000_000L, 1_720_000_000L
            )
        )
    }

    @Test
    fun usableMediaStoreCaptureDatesAreDetectedWithoutFileAccess() {
        assertTrue(isUsableMediaStoreCaptureDate(1_700_000_000_000L))
        assertFalse(isUsableMediaStoreCaptureDate(0L))
        assertFalse(isUsableMediaStoreCaptureDate(4_102_444_800_001L))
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
        val json = """{"photoTakenTime":{"timestamp":"1640000000"},"creationTime":{"timestamp":"1650000000"}}"""
        assertEquals(1_640_000_000_000L, MediaCaptureDateResolver.parseTakeoutTimestampMillis(json))
        assertTrue(MediaCaptureDateResolver.parseTakeoutCaptureTimestamp(json)?.isPhotoTakenTime == true)
    }

    @Test
    fun takeoutCreationTimeIsFallbackWhenPhotoTakenTimeIsMissing() {
        val json = """{"creationTime":{"timestamp":"1650000000"}}"""
        assertEquals(1_650_000_000_000L, MediaCaptureDateResolver.parseTakeoutTimestampMillis(json))
        assertFalse(MediaCaptureDateResolver.parseTakeoutCaptureTimestamp(json)?.isPhotoTakenTime == true)
    }

    @Test
    fun takeoutSidecarCandidatesIncludeGoogleSuffixes() {
        val candidates = MediaCaptureDateResolver.takeoutSidecarNames("IMG_123.jpg")
        assertEquals(true, "IMG_123.jpg.json" in candidates)
        assertEquals(true, "IMG_123.jpg.supplemental-metadata.json" in candidates)
    }

    @Test
    fun resolvedSnapshotTimestampStillMatchesOriginalMediaFingerprint() {
        val resolvedCaptureMillis = 1_640_000_000_000L
        val item = MediaItem(
            id = 7L,
            uri = "content://media/external/images/media/7",
            name = "IMG_20220314.jpg",
            mimeType = "image/jpeg",
            dateAddedSeconds = 1_700_000_000L,
            // MediaSnapshotCache stores the resolved capture date here on disk.
            dateTakenMillis = resolvedCaptureMillis,
            sizeBytes = 2_048L,
            width = 1_920,
            height = 1_080,
            relativePath = "Pictures/Camera/",
            isVideo = false,
            dateModifiedSeconds = 1_700_000_100L
        )

        assertTrue(
            captureDateCacheFingerprintMatches(
                cachedName = item.name,
                cachedDateTakenMillis = 0L,
                cachedCaptureTimestampMillis = resolvedCaptureMillis,
                cachedDateAddedSeconds = item.dateAddedSeconds,
                cachedDateModifiedSeconds = item.dateModifiedSeconds,
                cachedSizeBytes = item.sizeBytes,
                item = item
            )
        )
    }

    @Test
    fun freshMediaStoreRowMatchesCacheUsingRawDateTakenValue() {
        val resolvedCaptureMillis = 1_640_000_000_000L
        val item = MediaItem(
            id = 8L,
            uri = "content://media/external/images/media/8",
            name = "IMG_20220314.jpg",
            mimeType = "image/jpeg",
            dateAddedSeconds = 1_700_000_000L,
            // dateTakenMillis contains the resolved value displayed by the gallery.
            dateTakenMillis = resolvedCaptureMillis,
            sizeBytes = 2_048L,
            width = 1_920,
            height = 1_080,
            relativePath = "Pictures/Camera/",
            isVideo = false,
            dateModifiedSeconds = 1_700_000_100L,
            // The raw MediaStore DATE_TAKEN value remains unchanged across resolution.
            mediaStoreDateTakenMillis = 0L
        )

        assertTrue(
            captureDateCacheFingerprintMatches(
                cachedName = item.name,
                cachedDateTakenMillis = 0L,
                cachedCaptureTimestampMillis = resolvedCaptureMillis,
                cachedDateAddedSeconds = item.dateAddedSeconds,
                cachedDateModifiedSeconds = item.dateModifiedSeconds,
                cachedSizeBytes = item.sizeBytes,
                item = item
            )
        )
        assertFalse(
            captureDateCacheFingerprintMatches(
                cachedName = item.name,
                cachedDateTakenMillis = 1_600_000_000_000L,
                cachedCaptureTimestampMillis = resolvedCaptureMillis,
                cachedDateAddedSeconds = item.dateAddedSeconds,
                cachedDateModifiedSeconds = item.dateModifiedSeconds,
                cachedSizeBytes = item.sizeBytes,
                item = item
            )
        )
    }

    @Test
    fun changedMediaFingerprintInvalidatesResolvedDateCache() {
        val resolvedCaptureMillis = 1_640_000_000_000L
        val original = MediaItem(
            id = 7L,
            uri = "content://media/external/images/media/7",
            name = "IMG_20220314.jpg",
            mimeType = "image/jpeg",
            dateAddedSeconds = 1_700_000_000L,
            dateTakenMillis = resolvedCaptureMillis,
            sizeBytes = 2_048L,
            width = 1_920,
            height = 1_080,
            relativePath = "Pictures/Camera/",
            isVideo = false,
            dateModifiedSeconds = 1_700_000_100L
        )

        assertFalse(
            captureDateCacheFingerprintMatches(
                cachedName = original.name,
                cachedDateTakenMillis = 0L,
                cachedCaptureTimestampMillis = resolvedCaptureMillis,
                cachedDateAddedSeconds = original.dateAddedSeconds,
                cachedDateModifiedSeconds = original.dateModifiedSeconds,
                cachedSizeBytes = original.sizeBytes,
                item = original.copy(sizeBytes = original.sizeBytes + 1L)
            )
        )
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
