package com.amresalehin.emregallery

import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.ui.DayGroup
import com.amresalehin.emregallery.ui.FastScrollSection
import com.amresalehin.emregallery.ui.findNearestFastScrollSection
import com.amresalehin.emregallery.ui.findMagneticFastScrollSection
import com.amresalehin.emregallery.ui.buildFastScrollSections
import com.amresalehin.emregallery.ui.buildFastScrollSortPreviewSections
import com.amresalehin.emregallery.ui.fastScrollSortLabel
import com.amresalehin.emregallery.ui.formatFastScrollFileSize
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
    fun normalScrollPillWaitsForTwoItemBoundaries() {
        assertFalse(hasReachedNormalScrollDatePillThreshold(10, 10))
        assertFalse(hasReachedNormalScrollDatePillThreshold(10, 11))
        assertTrue(hasReachedNormalScrollDatePillThreshold(10, 12))
        assertTrue(hasReachedNormalScrollDatePillThreshold(10, 8))
    }

    @Test
    fun dayGroupingCreatesOneTrackMarkerPerDay() {
        val firstDay = DayGroup(date(2025, Calendar.MARCH, 20), "Thu, 20 Mar 2025", listOf(media(1)))
        val secondDay = DayGroup(date(2025, Calendar.MARCH, 12), "Wed, 12 Mar 2025", listOf(media(2)))
        val nextMonth = DayGroup(date(2025, Calendar.FEBRUARY, 28), "Fri, 28 Feb 2025", listOf(media(3)))
        val rows = listOf(
            firstDay to listOf(listOf(media(1))),
            secondDay to listOf(listOf(media(2))),
            nextMonth to listOf(listOf(media(3)))
        )

        val sections = buildFastScrollSections(rows, groupBy = "day", leadingItemCount = 1)

        assertEquals(listOf(1, 3, 5), sections.map { it.itemIndex })
        assertEquals(
            listOf(firstDay.dayLabel, secondDay.dayLabel, nextMonth.dayLabel),
            sections.map { it.label }
        )
        assertEquals(
            listOf(firstDay.dayKey, secondDay.dayKey, nextMonth.dayKey),
            sections.map { it.groupKey }
        )
    }

    @Test
    fun monthAndYearGroupingMarkersUseTheirOwnSectionLabels() {
        val february = DayGroup(
            dayKey = date(2026, Calendar.FEBRUARY, 1),
            dayLabel = "February",
            items = listOf(media(10))
        )
        val year = DayGroup(
            dayKey = date(2024, Calendar.JANUARY, 1),
            dayLabel = "2024",
            items = listOf(media(20))
        )

        val monthSections = buildFastScrollSections(
            groupedRows = listOf(february to listOf(listOf(media(10)))),
            groupBy = "month"
        )
        val yearSections = buildFastScrollSections(
            groupedRows = listOf(year to listOf(listOf(media(20)))),
            groupBy = "year"
        )

        assertEquals(
            SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(Date(february.dayKey)),
            monthSections.single().label
        )
        assertEquals("2024", yearSections.single().label)
    }

    @Test
    fun folderAndInitialGroupingProduceOneMarkerPerVisibleGroup() {
        val camera = DayGroup(1L, "Camera", listOf(media(1), media(2)))
        val downloads = DayGroup(2L, "Downloads", listOf(media(3)))
        val initialA = DayGroup(3L, "A", listOf(media(4)))
        val byFolder = buildFastScrollSections(
            listOf(
                camera to listOf(listOf(media(1), media(2))),
                downloads to listOf(listOf(media(3)))
            ),
            groupBy = "folder"
        )
        val byInitial = buildFastScrollSections(
            listOf(initialA to listOf(listOf(media(4)))),
            groupBy = "initial"
        )

        assertEquals(listOf("Camera", "Downloads"), byFolder.map { it.label })
        assertEquals(listOf("A"), byInitial.map { it.label })
        assertEquals(listOf(0, 2), byFolder.map { it.itemIndex })
    }

    @Test
    fun listModeUsesMediaRowsAndKeepsCollapsedGroupsOutOfFollowingOffsets() {
        val cameraItems = listOf(media(1), media(2))
        val downloadsItems = listOf(media(3))
        val camera = DayGroup(1L, "Camera", cameraItems)
        val downloads = DayGroup(2L, "Downloads", downloadsItems)
        val rows = listOf(
            camera to emptyList<List<MediaItem>>(),
            downloads to emptyList<List<MediaItem>>()
        )

        val dots = buildFastScrollSections(
            groupedRows = rows,
            groupBy = "folder",
            listMode = true,
            leadingItemCount = 1,
            collapsedGroupLabels = setOf("Camera")
        )
        val pill = buildFastScrollSortPreviewSections(
            groupedRows = rows,
            sortOrder = "name_asc",
            listMode = true,
            leadingItemCount = 1,
            collapsedGroupLabels = setOf("Camera")
        )

        assertEquals(listOf(1, 2), dots.map { it.itemIndex })
        assertEquals(listOf(3), pill.map { it.itemIndex })
        assertEquals(listOf("photo_3.jpg"), pill.map { it.label })
    }

    @Test
    fun ungroupedMediaDoesNotCreateTrackMarkersButStillHasSortPillValues() {
        val first = media(1).copy(name = "A.jpg")
        val second = media(2).copy(name = "B.jpg")
        val ungrouped = DayGroup(0L, "", listOf(first, second))
        val rows = listOf(ungrouped to listOf(listOf(first), listOf(second)))

        val dots = buildFastScrollSections(rows, groupBy = "none")
        val pill = buildFastScrollSortPreviewSections(rows, sortOrder = "name_asc")

        assertTrue(dots.isEmpty())
        assertEquals(listOf("A.jpg", "B.jpg"), pill.map { it.label })
        assertEquals(listOf(0, 1), pill.map { it.itemIndex })
    }

    @Test
    fun selectedSortFieldControlsPillEvenWhenMediaIsGrouped() {
        val named = media(10).copy(name = "Vacation.jpg")
        val sized = media(11).copy(sizeBytes = 2L * 1024L * 1024L)
        val addedAt = date(2026, Calendar.JANUARY, 15)
        val added = media(12).copy(
            dateAddedSeconds = addedAt / 1_000L,
            dateTakenMillis = date(2024, Calendar.JUNE, 5)
        )
        val camera = DayGroup(1L, "Camera", listOf(named, sized, added))
        val rows = listOf(
            camera to listOf(
                listOf(named),
                listOf(sized),
                listOf(added)
            )
        )

        val byName = buildFastScrollSortPreviewSections(rows, sortOrder = "name_asc")
        val bySize = buildFastScrollSortPreviewSections(rows, sortOrder = "size_desc")
        val byDateAdded = buildFastScrollSortPreviewSections(rows, sortOrder = "date_added_desc")
        val byDateTaken = buildFastScrollSortPreviewSections(rows, sortOrder = "date_taken_desc")

        assertEquals(listOf("Vacation.jpg", "photo_11.jpg", "photo_12.jpg"), byName.map { it.label })
        assertEquals(listOf("1.0 KB", "2.0 MB", "1.0 KB"), bySize.map { it.label })
        assertEquals(
            SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(addedAt)),
            byDateAdded.last().label
        )
        assertEquals(
            SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(added.dateTakenMillis)),
            byDateTaken.last().label
        )
        assertEquals(listOf(1, 2, 3), bySize.map { it.itemIndex })
    }

    @Test
    fun gridPillUsesFirstMediaItemInEachRenderedRow() {
        val firstRow = listOf(media(1).copy(name = "first.jpg"), media(2).copy(name = "second.jpg"))
        val secondRow = listOf(media(3).copy(name = "third.jpg"))
        val folder = DayGroup(1L, "Camera", firstRow + secondRow)
        val pill = buildFastScrollSortPreviewSections(
            groupedRows = listOf(folder to listOf(firstRow, secondRow)),
            sortOrder = "name_desc",
            leadingItemCount = 2
        )

        assertEquals(listOf(3, 4), pill.map { it.itemIndex })
        assertEquals(listOf("first.jpg", "third.jpg"), pill.map { it.label })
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
    fun magneticSectionLandingOnlyQualifiesWithinReleaseRadius() {
        val sections = listOf(
            FastScrollSection(itemIndex = 10, label = "January"),
            FastScrollSection(itemIndex = 30, label = "February")
        )

        assertEquals(
            10,
            findMagneticFastScrollSection(
                sections = sections,
                targetItemPosition = 11f,
                maxItemIndex = 100,
                maxThumbTravelPx = 1_000f,
                magnetRadiusPx = 22f
            )?.itemIndex
        )
        assertEquals(
            null,
            findMagneticFastScrollSection(
                sections = sections,
                targetItemPosition = 13f,
                maxItemIndex = 100,
                maxThumbTravelPx = 1_000f,
                magnetRadiusPx = 22f
            )
        )
        assertEquals(
            null,
            findMagneticFastScrollSection(
                sections = sections,
                targetItemPosition = 11f,
                maxItemIndex = 0,
                maxThumbTravelPx = 1_000f,
                magnetRadiusPx = 22f
            )
        )
    }

    @Test
    fun scrollbarMarkerSamplingIsBoundedButAlwaysKeepsTheActiveGroup() {
        assertTrue(shouldDrawFastScrollMarker(index = 0, markerCount = 120, sectionItemIndex = 10, activeItemIndex = 999))
        assertTrue(shouldDrawFastScrollMarker(index = 3, markerCount = 120, sectionItemIndex = 11, activeItemIndex = 999))
        assertTrue(shouldDrawFastScrollMarker(index = 8, markerCount = 120, sectionItemIndex = 42, activeItemIndex = 42))
        assertFalse(shouldDrawFastScrollMarker(index = 1, markerCount = 120, sectionItemIndex = 11, activeItemIndex = 42))
        assertFalse(shouldDrawFastScrollMarker(index = -1, markerCount = 120, sectionItemIndex = 11, activeItemIndex = null))
        assertFalse(shouldDrawFastScrollMarker(index = 0, markerCount = 0, sectionItemIndex = 0, activeItemIndex = null))
    }

    @Test
    fun sortLabelsUseCompactReadableFileSizesAndUnknownFallbacks() {
        assertEquals("0 B", formatFastScrollFileSize(0L))
        assertEquals("1.5 MB", formatFastScrollFileSize(1_572_864L))
        assertEquals("Unknown size", formatFastScrollFileSize(-1L))
        assertEquals("Unnamed file", fastScrollSortLabel(media(1).copy(name = ""), "name_asc"))
    }
}
