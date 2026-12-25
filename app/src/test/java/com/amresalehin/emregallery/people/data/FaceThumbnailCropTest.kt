package com.amresalehin.emregallery.people.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceThumbnailCropTest {

    @Test
    fun squareAvatarCropIncludesContextAroundTheDetectedFace() {
        val crop = calculateFaceCropRectPx(
            imageWidth = 1000,
            imageHeight = 800,
            faceLeft = 400f,
            faceTop = 300f,
            faceRight = 500f,
            faceBottom = 420f,
            expansion = 0.65f,
            square = true
        )

        assertNotNull(crop)
        crop!!
        assertEquals(276, crop.width)
        assertEquals(crop.width, crop.height)
        assertEquals(312, crop.left)
        assertEquals(222, crop.top)
        assertEquals(400f, crop.left.toFloat() + 88f, 0.01f)
        assertEquals(500f, crop.left.toFloat() + 188f, 0.01f)
    }

    @Test
    fun squareAvatarCropStaysInsideImageNearTopLeftEdge() {
        val crop = calculateFaceCropRectPx(
            imageWidth = 1000,
            imageHeight = 800,
            faceLeft = 0f,
            faceTop = 0f,
            faceRight = 100f,
            faceBottom = 120f,
            expansion = 0.65f,
            square = true
        )

        assertNotNull(crop)
        crop!!
        assertEquals(0, crop.left)
        assertEquals(0, crop.top)
        assertEquals(crop.width, crop.height)
        assertEquals(276, crop.width)
    }

    @Test
    fun squareAvatarCropCannotExceedTheShorterImageDimension() {
        val crop = calculateFaceCropRectPx(
            imageWidth = 1000,
            imageHeight = 300,
            faceLeft = 400f,
            faceTop = 80f,
            faceRight = 600f,
            faceBottom = 240f,
            expansion = 0.65f,
            square = true
        )

        assertNotNull(crop)
        crop!!
        assertEquals(300, crop.width)
        assertEquals(300, crop.height)
        assertEquals(0, crop.top)
    }

    @Test
    fun invalidOrFullyOutsideFaceBoundsReturnNoCrop() {
        assertNull(
            calculateFaceCropRectPx(
                imageWidth = 100,
                imageHeight = 100,
                faceLeft = 110f,
                faceTop = 20f,
                faceRight = 130f,
                faceBottom = 60f,
                expansion = 0.65f,
                square = true
            )
        )
    }

    @Test
    fun alignOriginalDimensionsSwapsWhenThumbnailIsExifRotated() {
        val aligned = alignOriginalDimensionsToThumbnail(
            rawWidth = 4000,
            rawHeight = 3000,
            thumbWidth = 315,
            thumbHeight = 420
        )
        assertEquals(3000 to 4000, aligned)
    }

    @Test
    fun alignOriginalDimensionsPreservesMatchingOrientationAndSquares() {
        assertEquals(
            4000 to 3000,
            alignOriginalDimensionsToThumbnail(4000, 3000, 420, 315)
        )
        assertEquals(
            3000 to 3000,
            alignOriginalDimensionsToThumbnail(3000, 3000, 420, 420)
        )
        assertNull(alignOriginalDimensionsToThumbnail(0, 3000, 420, 315))
    }

    @Test
    fun thumbnailAspectCompatibilityAcceptsProportionalAndRejectsCenterCropped() {
        assertTrue(isThumbnailAspectCompatible(4000, 3000, 420, 315))
        assertTrue(isThumbnailAspectCompatible(3000, 4000, 315, 420))
        assertFalse(isThumbnailAspectCompatible(4000, 3000, 420, 420))
    }

    @Test
    fun cacheKeyChangesOnUriInvalidation() {
        val uri = "content://media/external/images/media/42"
        val before = FaceThumbnailFetcher.buildCacheKey(uri, faceIndex = 0)
        FaceThumbnailFetcher.invalidate(uri)
        val after = FaceThumbnailFetcher.buildCacheKey(uri, faceIndex = 0)
        assertNotEquals(before, after)
    }
}
