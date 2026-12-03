package com.amresalehin.emregallery

import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.ui.DayGroup
import com.amresalehin.emregallery.ui.FastScrollSection
import com.amresalehin.emregallery.ui.findNearestFastScrollSection
import com.amresalehin.emregallery.ui.buildFastScrollSections
import com.amresalehin.emregallery.ui.buildFastScrollPreviewSections
import com.amresalehin.emregallery.ui.hasReachedNormalScrollDatePillThreshold
import com.amresalehin.emregallery.ui.shouldDrawFastScrollMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class FastScrollSectionsTest {
    private fun media(id: Long) = MediaItem(
        id = id,
        uri = "content://media/external/images/$id",
        name = "photo_$id.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = id,
        dateTakenMillis = id * 1_000L,
        sizeBytes = 1_024L,
        width = 100,
        height = 100,
        relativePath = "",
        isVideo = false
    )

    private fun date(year: Int, month: Int, day: Int): Long =
        Calendar.getInstance().apply {
            set(year, month, day, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun normalScrollDatePillWaitsForTwoItemBoundaries() {
        assertEquals(false, hasReachedNormalScrollDatePillThreshold(10, 10))
        assertEquals(false, hasReachedNormalScrollDatePillThreshold(10, 11))
        assertEquals(true, hasReachedNormalScrollDatePillThreshold(10, 12))
        assertEquals(true, hasReachedNormalScrollDatePillThreshold(10, 8))
    }

    @Test
    fun dayGroupingCreatesOneMagneticAnchorPerMonth() {
        val firstDay = DayGroup(date(2025, Calendar.MARCH, 20), "Thu, 20 Mar 2025", listOf(media(1)))
        val secondDay = DayGroup(date(2025, Calendar.MARCH, 12), "Wed, 12 Mar 2025", listOf(media(2)))
        val nextMonth = DayGroup(date(2025, Calendar.FEBRUARY, 28), "Fri, 28 Feb 2025", listOf(media(3)))
        val rows = listOf(
            firstDay to listOf(listOf(media(1))),
            secondDay to listOf(listOf(media(2))),
            nextMonth to listOf(listOf(media(3)))
        )

        val sections = buildFastScrollSections(rows, groupBy = "day", leadingItemCount = 1)

        assertEquals(listOf(1, 5), sections.map { it.itemIndex })
        val formatter = SimpleDateFormat("MMM yyyy", Locale.getDefault())
        assertEquals(
            listOf(formatter.format(Date(firstDay.dayKey)), formatter.format(Date(nextMonth.dayKey))),
            sections.map { it.label }
        )
        assertEquals(
            listOf(firstDay.dayKey, nextMonth.dayKey),
            sections.map { it.groupKey }
        )
    }

    @Test
    fun dayGroupingProvidesFullDatePillLabelsForEveryDayWithoutChangingMonthlyDots() {
        val firstDay = DayGroup(date(2026, Calendar.NOVEMBER, 30), "Today", listOf(media(1)))
        val secondDay = DayGroup(date(2026, Calendar.NOVEMBER, 29), "Sun, 29 Nov", listOf(media(2)))
        val nextMonth = DayGroup(date(2026, Calendar.OCTOBER, 31), "Sat, 31 Oct", listOf(media(3)))
        val rows = listOf(
            firstDay to listOf(listOf(media(1))),
            secondDay to listOf(listOf(media(2))),
            nextMonth to listOf(listOf(media(3)))
        )

        val dotSections = buildFastScrollSections(rows, groupBy = "day", leadingItemCount = 1)
        val previewSections = buildFastScrollPreviewSections(rows, groupBy = "day", leadingItemCount = 1)
        val formatter = SimpleDateFormat("d MMM yyyy", Locale.getDefault())

        assertEquals(2, dotSections.size)
        assertEquals(listOf(1, 3, 5), previewSections.map { it.itemIndex })
        assertEquals(
            listOf(firstDay, secondDay, nextMonth).map { formatter.format(Date(it.dayKey)) },
            previewSections.map { it.label }
        )
    }

    @Test
    fun monthGroupingKeepsTheYearInItsTimelineLabel() {
        val february = DayGroup(
            dayKey = date(2026, Calendar.FEBRUARY, 1),
            dayLabel = "February",
            items = listOf(media(10))
        )
        val sections = buildFastScrollSections(
            groupedRows = listOf(february to listOf(listOf(media(10)))),
            groupBy = "month"
        )

        assertEquals(
            SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(Date(february.dayKey)),
            sections.single().label
        )
        assertEquals(february.dayKey, sections.single().groupKey)
    }

    @Test
    fun listModeCountsMediaItemsInsteadOfGridRows() {
        val camera = DayGroup(1L, "Camera", listOf(media(1), media(2)))
        val downloads = DayGroup(2L, "Downloads", listOf(media(3)))
        val rows = listOf(camera to emptyList<List<MediaItem>>(), downloads to emptyList())

        val sections = buildFastScrollSections(
            groupedRows = rows,
            groupBy = "folder",
            listMode = true,
            leadingItemCount = 1
        )

        assertEquals(listOf(1, 4), sections.map { it.itemIndex })
        assertEquals(listOf("Camera", "Downloads"), sections.map { it.label })
    }

    @Test
    fun ungroupedMediaDoesNotCreateFakeSectionMarkers() {
        val allMedia = DayGroup(0L, "", listOf(media(1), media(2)))
        val sections = buildFastScrollSections(
            groupedRows = listOf(allMedia to listOf(listOf(media(1), media(2)))),
            groupBy = "none"
        )
        assertTrue(sections.isEmpty())
    }
    @Test
    fun nearestMagneticSectionSearchChecksAdjacentSortedAnchors() {
        val sections = listOf(
            FastScrollSection(itemIndex = 10, label = "January"),
            FastScrollSection(itemIndex = 30, label = "February"),
            FastScrollSection(itemIndex = 70, label = "March"),
            FastScrollSection(itemIndex = 120, label = "April")
        )

        assertEquals(10, findNearestFastScrollSection(sections, 18.0f)?.itemIndex)
        assertEquals(30, findNearestFastScrollSection(sections, 28.0f)?.itemIndex)
        assertEquals(120, findNearestFastScrollSection(sections, 150.0f)?.itemIndex)
        assertEquals(null, findNearestFastScrollSection(emptyList(), 5.0f))
    }

    @Test
    fun scrollbarMarkerSamplingIsBoundedButAlwaysKeepsTheActiveSection() {
        assertTrue(shouldDrawFastScrollMarker(index = 0, markerCount = 120, sectionItemIndex = 10, activeItemIndex = 999))
        assertTrue(shouldDrawFastScrollMarker(index = 3, markerCount = 120, sectionItemIndex = 11, activeItemIndex = 999))
        // This marker is not on the sampling stride, but it is the active LazyColumn section.
        assertTrue(shouldDrawFastScrollMarker(index = 8, markerCount = 120, sectionItemIndex = 42, activeItemIndex = 42))
        assertFalse(shouldDrawFastScrollMarker(index = 1, markerCount = 120, sectionItemIndex = 11, activeItemIndex = 42))
        assertFalse(shouldDrawFastScrollMarker(index = -1, markerCount = 120, sectionItemIndex = 11, activeItemIndex = null))
        assertFalse(shouldDrawFastScrollMarker(index = 0, markerCount = 0, sectionItemIndex = 0, activeItemIndex = null))
    }

}
