package com.amresalehin.emregallery.gallery.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeSlideSelectionPathTest {

    @Test
    fun horizontalDragIntersectsEveryTileAlongThePath() {
        val dragStart = Offset(0f, 15f)
        val dragEnd = Offset(50f, 15f)
        val firstTile = Rect(10f, 10f, 20f, 20f)
        val middleTile = Rect(25f, 10f, 35f, 20f)
        val lastTile = Rect(40f, 10f, 48f, 20f)

        val entries = listOf(firstTile, middleTile, lastTile)
            .mapNotNull { segmentEntryFraction(dragStart, dragEnd, it) }

        assertEquals(3, entries.size)
        assertEquals(listOf(0.2f, 0.5f, 0.8f), entries)
    }

    @Test
    fun diagonalDragIntersectsTilesBetweenPointerSamples() {
        val entry = segmentEntryFraction(
            start = Offset(0f, 0f),
            end = Offset(50f, 50f),
            rect = Rect(20f, 20f, 30f, 30f)
        )

        assertEquals(0.4f, entry!!, 0.0001f)
    }

    @Test
    fun pathDoesNotSelectTilesOutsideItsTrajectory() {
        val entry = segmentEntryFraction(
            start = Offset(0f, 0f),
            end = Offset(50f, 0f),
            rect = Rect(20f, 10f, 30f, 20f)
        )

        assertNull(entry)
    }

    @Test
    fun segmentStartingInsideTileSelectsItImmediately() {
        val entry = segmentEntryFraction(
            start = Offset(15f, 15f),
            end = Offset(40f, 15f),
            rect = Rect(10f, 10f, 20f, 20f)
        )

        assertEquals(0f, entry!!, 0.0001f)
    }

    @Test
    fun stationaryPointerInsideTileStillHitsItDuringAutoScroll() {
        val entry = segmentEntryFraction(
            start = Offset(15f, 15f),
            end = Offset(15f, 15f),
            rect = Rect(10f, 10f, 20f, 20f)
        )

        assertEquals(0f, entry!!, 0.0001f)
    }
    @Test
    fun inclusiveSelectionRangeIncludesEveryItemBetweenEndpoints() {
        assertEquals(2..7, inclusiveSelectionRange(2, 7, 10))
    }

    @Test
    fun inclusiveSelectionRangeWorksWhenDraggingBackwards() {
        assertEquals(2..7, inclusiveSelectionRange(7, 2, 10))
    }

    @Test
    fun inclusiveSelectionRangeRejectsInvalidIndices() {
        assertNull(inclusiveSelectionRange(-1, 2, 5))
        assertNull(inclusiveSelectionRange(2, 5, 5))
        assertNull(inclusiveSelectionRange(0, 0, 0))
    }

}
