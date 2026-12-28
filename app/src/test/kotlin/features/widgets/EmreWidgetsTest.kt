package com.amresalehin.emre.widgets

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmreWidgetsTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `WidgetIntent round-trips every target and optional mediaUri`() {
        for (target in WidgetTarget.entries) {
            val mediaUri = if (target == WidgetTarget.MEDIA_VIEWER) {
                "content://media/external/images/media/42"
            } else {
                null
            }
            val intent = WidgetIntent.create(context, target, mediaUri)
            val parsed = WidgetIntent.parse(intent, requestId = 7L)
            assertNotNull("Expected parsed request for $target", parsed)
            assertEquals(7L, parsed?.requestId)
            assertEquals(target, parsed?.target)
            assertEquals(mediaUri, parsed?.mediaUri)

            WidgetIntent.clearExtras(intent)
            assertNull(WidgetIntent.parse(intent, requestId = 8L))
        }
    }

    @Test
    fun `WidgetPrefs persists, updates, and deletes photo widget configuration`() {
        val widgetId = 9012
        WidgetPrefs.deletePhotoConfig(context, widgetId)

        val defaultCfg = WidgetPrefs.loadPhotoConfig(context, widgetId)
        assertEquals(PhotoWidgetSource.RECENT, defaultCfg.source)
        assertTrue(defaultCfg.showCaption)
        assertNull(defaultCfg.currentUri)
        assertEquals(0, defaultCfg.currentIndex)

        val saved = PhotoWidgetConfig(
            source = PhotoWidgetSource.ON_THIS_DAY,
            showCaption = false,
            currentUri = "content://media/external/images/media/99",
            currentIndex = 4
        )
        WidgetPrefs.savePhotoConfig(context, widgetId, saved)
        assertEquals(saved, WidgetPrefs.loadPhotoConfig(context, widgetId))

        WidgetPrefs.updateDisplayedPhoto(
            context = context,
            appWidgetId = widgetId,
            uri = "content://media/external/images/media/100",
            index = 5
        )
        val afterUpdate = WidgetPrefs.loadPhotoConfig(context, widgetId)
        assertEquals("content://media/external/images/media/100", afterUpdate.currentUri)
        assertEquals(5, afterUpdate.currentIndex)
        assertEquals(PhotoWidgetSource.ON_THIS_DAY, afterUpdate.source)
        assertFalse(afterUpdate.showCaption)

        WidgetPrefs.deletePhotoConfig(context, widgetId)
        assertEquals(PhotoWidgetSource.RECENT, WidgetPrefs.loadPhotoConfig(context, widgetId).source)
    }

    @Test
    fun `WidgetMediaDataSource formats compact counts and On This Day dates accurately`() {
        assertEquals("0", WidgetMediaDataSource.formatCompactCount(-5))
        assertEquals("42", WidgetMediaDataSource.formatCompactCount(42))
        assertEquals("1.5K", WidgetMediaDataSource.formatCompactCount(1_500))
        assertEquals("12.3K", WidgetMediaDataSource.formatCompactCount(12_345))
        assertEquals("2.4M", WidgetMediaDataSource.formatCompactCount(2_400_000))

        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 28, 12, 0, 0) }.timeInMillis
        val twoYearsAgo = Calendar.getInstance().apply { set(2024, Calendar.DECEMBER, 28, 9, 30, 0) }.timeInMillis
        val sameYear = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 28, 8, 0, 0) }.timeInMillis
        val otherDay = Calendar.getInstance().apply { set(2024, Calendar.DECEMBER, 27, 9, 30, 0) }.timeInMillis

        assertTrue(WidgetMediaDataSource.isOnThisDay(twoYearsAgo, now))
        assertFalse(WidgetMediaDataSource.isOnThisDay(sameYear, now))
        assertFalse(WidgetMediaDataSource.isOnThisDay(otherDay, now))
        assertEquals(
            "2 years ago",
            WidgetMediaDataSource.formatPhotoCaption(twoYearsAgo, PhotoWidgetSource.ON_THIS_DAY, now)
        )
    }

    @Test
    fun `pickNextPhotoIndex advances sequentially and avoids immediate repeats in random mode`() {
        assertEquals(0, WidgetMediaDataSource.pickNextPhotoIndex(1, 0, PhotoWidgetSource.RECENT, advance = true))
        assertEquals(1, WidgetMediaDataSource.pickNextPhotoIndex(5, 0, PhotoWidgetSource.RECENT, advance = true))
        assertEquals(0, WidgetMediaDataSource.pickNextPhotoIndex(5, 4, PhotoWidgetSource.RECENT, advance = true))
        assertEquals(3, WidgetMediaDataSource.pickNextPhotoIndex(5, 3, PhotoWidgetSource.RECENT, advance = false))

        val nextRandom = WidgetMediaDataSource.pickNextPhotoIndex(
            poolSize = 4,
            currentIndex = 2,
            source = PhotoWidgetSource.RANDOM,
            advance = true,
            random = Random(42)
        )
        assertTrue(nextRandom in 0..3)
        assertTrue(nextRandom != 2)
    }

    @Test
    fun `All four widget providers build valid RemoteViews without throwing`() {
        val searchViews = EmreSearchWidgetProvider.buildRemoteViews(context, appWidgetId = 1)
        assertNotNull(searchViews)

        val quickActionViews = EmreQuickActionsWidgetProvider.buildRemoteViews(context, appWidgetId = 2)
        assertNotNull(quickActionViews)

        val pulseViews = EmrePulseWidgetProvider.buildRemoteViews(
            context = context,
            appWidgetId = 3,
            snapshot = WidgetLibrarySnapshot(
                photoCount = 1_240,
                videoCount = 86,
                favouriteCount = 54,
                hasPermission = true
            )
        )
        assertNotNull(pulseViews)

        val emptyPhotoViews = EmrePhotoFrameWidgetProvider.buildRemoteViews(
            context = context,
            appWidgetId = 4,
            config = PhotoWidgetConfig(),
            selection = WidgetPhotoSelection.NoPermission,
            bitmap = null
        )
        assertNotNull(emptyPhotoViews)

        val sampleBitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.RGB_565)
        val populatedPhotoViews = EmrePhotoFrameWidgetProvider.buildRemoteViews(
            context = context,
            appWidgetId = 5,
            config = PhotoWidgetConfig(source = PhotoWidgetSource.FAVOURITES, showCaption = true),
            selection = WidgetPhotoSelection.Selected(
                uri = "content://media/external/images/media/7",
                caption = "Favourite · Dec 28, 2026",
                index = 0
            ),
            bitmap = sampleBitmap
        )
        assertNotNull(populatedPhotoViews)
        sampleBitmap.recycle()
    }
}
