package com.amresalehin.emregallery

import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.ui.DayGroup
import com.amresalehin.emregallery.ui.buildFastScrollSections
import com.amresalehin.emregallery.ui.buildFastScrollYearMarkers
import com.amresalehin.emregallery.ui.buildFastScrollMonthMarkers
import com.amresalehin.emregallery.ui.isActiveMonthMarker
import com.amresalehin.emregallery.ui.FastScrollSection
import com.amresalehin.emregallery.ui.FastScrollYearMarker
import com.amresalehin.emregallery.ui.buildFastScrollDateMarkers
import com.amresalehin.emregallery.ui.findActiveFastScrollDateMarker
import com.amresalehin.emregallery.ui.isActiveYearMarker
import com.amresalehin.emregallery.ui.groupMediaByYear
import com.amresalehin.emregallery.ui.groupMediaByDay
import org.junit.Assert.assertEquals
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
    fun yearMarkersUseActualYearBoundariesInsteadOfEveryMonth() {
        val nov2026 = DayGroup(date(2026, Calendar.NOVEMBER, 9), "Mon, 9 Nov 2026", listOf(media(21)))
        val oct2026 = DayGroup(date(2026, Calendar.OCTOBER, 8), "Thu, 8 Oct 2026", listOf(media(22)))
        val dec2025 = DayGroup(date(2025, Calendar.DECEMBER, 4), "Thu, 4 Dec 2025", listOf(media(23)))
        val jan1930 = DayGroup(date(1930, Calendar.JANUARY, 3), "Fri, 3 Jan 1930", listOf(media(24)))
        val sections = buildFastScrollSections(
            groupedRows = listOf(
                nov2026 to listOf(listOf(media(21))),
                oct2026 to listOf(listOf(media(22))),
                dec2025 to listOf(listOf(media(23))),
                jan1930 to listOf(listOf(media(24)))
            ),
            groupBy = "day"
        )

        val markers = buildFastScrollYearMarkers(sections)

        assertEquals(listOf("2026", "2025", "1930"), markers.map { it.label })
        assertEquals(
            listOf(sections[0].itemIndex, sections[2].itemIndex, sections[3].itemIndex),
            markers.map { it.itemIndex }
        )
    }

    @Test
    fun monthBoundaryMarkersUseActualSectionsAndAddYearAtYearTransition() {
        val november2026 = DayGroup(date(2026, Calendar.NOVEMBER, 9), "Mon, 9 Nov 2026", listOf(media(21)))
        val october2026 = DayGroup(date(2026, Calendar.OCTOBER, 8), "Thu, 8 Oct 2026", listOf(media(22)))
        val january2026 = DayGroup(date(2026, Calendar.JANUARY, 8), "Thu, 8 Jan 2026", listOf(media(23)))
        val december2025 = DayGroup(date(2025, Calendar.DECEMBER, 4), "Thu, 4 Dec 2025", listOf(media(24)))
        val sections = buildFastScrollSections(
            groupedRows = listOf(
                november2026 to listOf(listOf(media(21))),
                october2026 to listOf(listOf(media(22))),
                january2026 to listOf(listOf(media(23))),
                december2025 to listOf(listOf(media(24)))
            ),
            groupBy = "day"
        )

        val markers = buildFastScrollMonthMarkers(sections)

        val monthFormat = SimpleDateFormat("MMM", Locale.getDefault())
        val monthYearFormat = SimpleDateFormat("MMM yyyy", Locale.getDefault())
        assertEquals(
            listOf(
                monthFormat.format(Date(november2026.dayKey)),
                monthFormat.format(Date(october2026.dayKey)),
                monthFormat.format(Date(january2026.dayKey)),
                monthYearFormat.format(Date(december2025.dayKey))
            ),
            markers.map { it.label }
        )
        assertEquals(sections.map { it.itemIndex }, markers.map { it.itemIndex })
        assertTrue(isActiveMonthMarker(markers[1], sections[1]))
        assertTrue(!isActiveMonthMarker(markers[0], sections[1]))
    }

    @Test
    fun activeMonthYearSuppressesOnlyItsDuplicateYearMarker() {
        val activeNovember = FastScrollSection(
            itemIndex = 12,
            label = "Nov 2025",
            groupKey = date(2025, Calendar.NOVEMBER, 9)
        )
        val currentYear = FastScrollYearMarker(itemIndex = 12, label = "2025")
        val previousYear = FastScrollYearMarker(itemIndex = 80, label = "2024")

        assertTrue(isActiveYearMarker(currentYear, activeNovember))
        assertTrue(!isActiveYearMarker(previousYear, activeNovember))
    }

    @Test
    fun syntheticActiveSectionsDoNotSuppressCalendarYearMarkers() {
        val folderSection = FastScrollSection(
            itemIndex = 4,
            label = "Camera",
            groupKey = null
        )
        val yearMarker = FastScrollYearMarker(itemIndex = 4, label = "2025")

        assertTrue(!isActiveYearMarker(yearMarker, folderSection))
    }

    @Test
    fun preEpochCaptureDatesRemainInTheirActualYear() {
        val historic = media(40).copy(
            dateTakenMillis = date(1930, Calendar.JANUARY, 3),
            dateAddedSeconds = 1_700_000_000L
        )
        val dayGroups = groupMediaByDay(listOf(historic))
        assertTrue(dayGroups.single().dayLabel.endsWith("1930"))
        val daySections = buildFastScrollSections(
            groupedRows = dayGroups.map { group -> group to listOf(listOf(historic)) },
            groupBy = "day"
        )
        assertEquals(listOf("1930"), buildFastScrollYearMarkers(daySections).map { it.label })
        val historicDateMarker = buildFastScrollDateMarkers(
            groupedRows = dayGroups.map { group -> group to listOf(listOf(historic)) },
            groupBy = "day"
        ).single()
        assertEquals(
            SimpleDateFormat("d MMM yyyy, EEEE", Locale.getDefault())
                .format(Date(historic.dateTakenMillis)),
            historicDateMarker.label
        )

        val groups = groupMediaByYear(listOf(historic))
        assertEquals(listOf("1930"), groups.map { it.dayLabel })
        val sections = buildFastScrollSections(
            groupedRows = groups.map { group -> group to listOf(listOf(historic)) },
            groupBy = "year"
        )
        assertEquals(listOf("1930"), buildFastScrollYearMarkers(sections).map { it.label })
    }

    @Test
    fun syntheticFolderAnchorsDoNotBecomeYearMarkers() {
        val sections = buildFastScrollSections(
            groupedRows = listOf(
                DayGroup(0L, "Camera", listOf(media(31))) to emptyList(),
                DayGroup(1L, "Downloads", listOf(media(32))) to emptyList()
            ),
            groupBy = "folder",
            listMode = true
        )

        assertTrue(buildFastScrollYearMarkers(sections).isEmpty())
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
    fun dateMarkersFollowRenderedGridRowsAndTrackDayChangesWithinAMonth() {
        val nov20 = date(2026, Calendar.NOVEMBER, 20)
        val nov19 = date(2026, Calendar.NOVEMBER, 19)
        val first = media(51).copy(dateTakenMillis = nov20, dateAddedSeconds = 0L)
        val second = media(52).copy(dateTakenMillis = nov20, dateAddedSeconds = 0L)
        val third = media(53).copy(dateTakenMillis = nov19, dateAddedSeconds = 0L)
        val fourth = media(54).copy(dateTakenMillis = nov19, dateAddedSeconds = 0L)
        val month = DayGroup(
            dayKey = date(2026, Calendar.NOVEMBER, 1),
            dayLabel = "November",
            items = listOf(first, second, third, fourth)
        )

        val markers = buildFastScrollDateMarkers(
            groupedRows = listOf(month to listOf(listOf(first, second), listOf(third, fourth))),
            groupBy = "month"
        )

        val currentYear = Calendar.getInstance().get(Calendar.YEAR)
        val format = SimpleDateFormat(
            if (currentYear == 2026) "d MMM, EEEE" else "d MMM yyyy, EEEE",
            Locale.getDefault()
        )
        assertEquals(listOf(0, 2), markers.map { it.itemIndex })
        assertEquals(
            listOf(format.format(Date(nov20)), format.format(Date(nov19))),
            markers.map { it.label }
        )
    }

    @Test
    fun listDateMarkersUseMediaItemIndicesAndAnchorFirstDateToItsHeader() {
        val nov20 = date(2026, Calendar.NOVEMBER, 20)
        val nov19 = date(2026, Calendar.NOVEMBER, 19)
        val first = media(61).copy(dateTakenMillis = nov20, dateAddedSeconds = 0L)
        val second = media(62).copy(dateTakenMillis = nov20, dateAddedSeconds = 0L)
        val third = media(63).copy(dateTakenMillis = nov19, dateAddedSeconds = 0L)
        val folder = DayGroup(0L, "Camera", listOf(first, second, third))

        val markers = buildFastScrollDateMarkers(
            groupedRows = listOf(folder to emptyList()),
            groupBy = "folder",
            listMode = true,
            leadingItemCount = 2
        )

        assertEquals(listOf(2, 5), markers.map { it.itemIndex })
    }

    @Test
    fun historicalDateMarkerIncludesItsYear() {
        val previousYear = Calendar.getInstance().get(Calendar.YEAR) - 1
        val historicDate = date(previousYear, Calendar.JANUARY, 20)
        val historic = media(71).copy(dateTakenMillis = historicDate, dateAddedSeconds = 0L)
        val group = DayGroup(0L, "Camera", listOf(historic))

        val marker = buildFastScrollDateMarkers(
            groupedRows = listOf(group to listOf(listOf(historic))),
            groupBy = "folder"
        ).single()

        val expected = SimpleDateFormat("d MMM yyyy, EEEE", Locale.getDefault())
            .format(Date(historicDate))
        assertEquals(expected, marker.label)
    }

    @Test
    fun activeDateLookupUsesLastAnchorAtOrBeforeVisibleItem() {
        val markers = listOf(
            com.amresalehin.emregallery.ui.FastScrollDateMarker(2, "20 Nov, Sunday"),
            com.amresalehin.emregallery.ui.FastScrollDateMarker(5, "19 Nov, Saturday"),
            com.amresalehin.emregallery.ui.FastScrollDateMarker(9, "18 Nov, Friday")
        )

        assertEquals(null, findActiveFastScrollDateMarker(markers, 1))
        assertEquals(markers[0], findActiveFastScrollDateMarker(markers, 4))
        assertEquals(markers[1], findActiveFastScrollDateMarker(markers, 8))
        assertEquals(markers[2], findActiveFastScrollDateMarker(markers, 9))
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
}
