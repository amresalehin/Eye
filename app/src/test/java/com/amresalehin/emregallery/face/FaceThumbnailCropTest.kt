package com.amresalehin.emregallery.face

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
}
