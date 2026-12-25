package com.amresalehin.emregallery.people.ui

import com.amresalehin.emregallery.studio.imagetoolbox.NormalizedCropRect
import org.junit.Assert.assertEquals
import org.junit.Test
import com.amresalehin.emregallery.studio.imagetoolbox.CropDragHandle
import com.amresalehin.emregallery.studio.imagetoolbox.applyCropDrag
import com.amresalehin.emregallery.studio.imagetoolbox.resolveCropDragHandle

class InteractiveCropLogicTest {
    private val rect = NormalizedCropRect(0.2f, 0.2f, 0.8f, 0.8f)

    @Test
    fun resolveCropDragHandleDetectsCornersEdgesAndInterior() {
        val w = 1000f
        val h = 1000f
        assertEquals(
            CropDragHandle.TOP_LEFT,
            resolveCropDragHandle(205f, 205f, w, h, rect, cornerHitRadiusPx = 30f, edgeHitBandPx = 24f)
        )
        assertEquals(
            CropDragHandle.LEFT,
            resolveCropDragHandle(205f, 500f, w, h, rect, cornerHitRadiusPx = 30f, edgeHitBandPx = 24f)
        )
        assertEquals(
            CropDragHandle.RIGHT,
            resolveCropDragHandle(795f, 500f, w, h, rect, cornerHitRadiusPx = 30f, edgeHitBandPx = 24f)
        )
        assertEquals(
            CropDragHandle.TOP,
            resolveCropDragHandle(500f, 205f, w, h, rect, cornerHitRadiusPx = 30f, edgeHitBandPx = 24f)
        )
        assertEquals(
            CropDragHandle.BOTTOM,
            resolveCropDragHandle(500f, 795f, w, h, rect, cornerHitRadiusPx = 30f, edgeHitBandPx = 24f)
        )
        assertEquals(
            CropDragHandle.MOVE,
            resolveCropDragHandle(500f, 500f, w, h, rect, cornerHitRadiusPx = 30f, edgeHitBandPx = 24f)
        )
        assertEquals(
            CropDragHandle.NONE,
            resolveCropDragHandle(50f, 50f, w, h, rect, cornerHitRadiusPx = 30f, edgeHitBandPx = 24f)
        )
    }

    @Test
    fun freeFormEdgeDragMovesOnlyDraggedSide() {
        val leftDragged = applyCropDrag(rect, CropDragHandle.LEFT, dx = 0.1f, dy = 0.2f, normRatio = null)
        assertEquals(0.3f, leftDragged.left, 1e-4f)
        assertEquals(0.2f, leftDragged.top, 1e-4f)
        assertEquals(0.8f, leftDragged.right, 1e-4f)
        assertEquals(0.8f, leftDragged.bottom, 1e-4f)

        val topDragged = applyCropDrag(rect, CropDragHandle.TOP, dx = 0.2f, dy = 0.15f, normRatio = null)
        assertEquals(0.2f, topDragged.left, 1e-4f)
        assertEquals(0.35f, topDragged.top, 1e-4f)
        assertEquals(0.8f, topDragged.right, 1e-4f)
        assertEquals(0.8f, topDragged.bottom, 1e-4f)
    }

    @Test
    fun aspectLockedEdgeDragMaintainsAspectRatioAndOppositeAnchor() {
        val rightDragged = applyCropDrag(rect, CropDragHandle.RIGHT, dx = -0.2f, dy = 0f, normRatio = 1f)
        assertEquals(0.2f, rightDragged.left, 1e-4f)
        assertEquals(0.6f, rightDragged.right, 1e-4f)
        assertEquals(0.4f, rightDragged.width, 1e-4f)
        assertEquals(0.4f, rightDragged.height, 1e-4f)
        assertEquals(0.3f, rightDragged.top, 1e-4f)
        assertEquals(0.7f, rightDragged.bottom, 1e-4f)

        val bottomDragged = applyCropDrag(rect, CropDragHandle.BOTTOM, dx = 0f, dy = -0.2f, normRatio = 1f)
        assertEquals(0.2f, bottomDragged.top, 1e-4f)
        assertEquals(0.6f, bottomDragged.bottom, 1e-4f)
        assertEquals(0.4f, bottomDragged.width, 1e-4f)
        assertEquals(0.4f, bottomDragged.height, 1e-4f)
    }
}
