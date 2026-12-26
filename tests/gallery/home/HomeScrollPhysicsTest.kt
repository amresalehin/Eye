package com.amresalehin.emregallery.gallery.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeScrollPhysicsTest {

    @Test
    fun gentleNudgeVelocityRemainsUnboosted() {
        assertEquals(0f, computeGalleryFlingVelocity(0f), 0.001f)
        assertEquals(450f, computeGalleryFlingVelocity(450f), 0.001f)
        assertEquals(-900f, computeGalleryFlingVelocity(-900f), 0.001f)
    }

    @Test
    fun fastFlickVelocityScalesSmoothlyUpToMaxMultiplierAndPreservesSign() {
        val midVelocity = 1_850f
        val boostedMid = computeGalleryFlingVelocity(midVelocity)
        assertTrue(boostedMid > midVelocity)
        assertTrue(boostedMid < midVelocity * GALLERY_FLING_MAX_MULTIPLIER)

        val fullVelocity = 3_000f
        assertEquals(
            fullVelocity * GALLERY_FLING_MAX_MULTIPLIER,
            computeGalleryFlingVelocity(fullVelocity),
            0.01f
        )
        assertEquals(
            -fullVelocity * GALLERY_FLING_MAX_MULTIPLIER,
            computeGalleryFlingVelocity(-fullVelocity),
            0.01f
        )
    }

    @Test
    fun extremeVelocityIsCappedAndNonFiniteReturnsZero() {
        assertEquals(GALLERY_FLING_MAX_ABS_VELOCITY, computeGalleryFlingVelocity(50_000f), 0.01f)
        assertEquals(-GALLERY_FLING_MAX_ABS_VELOCITY, computeGalleryFlingVelocity(-50_000f), 0.01f)
        assertEquals(0f, computeGalleryFlingVelocity(Float.NaN), 0.001f)
        assertEquals(0f, computeGalleryFlingVelocity(Float.POSITIVE_INFINITY), 0.001f)
    }
}
