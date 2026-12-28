package com.amresalehin.emregallery.core.catalog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaColorPaletteStoreTest {

    private lateinit var context: Context
    private lateinit var store: MediaColorPaletteStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        MediaColorPaletteStore.resetInstanceForTests()
        context.deleteDatabase("emre_media_colors.db")
        store = MediaColorPaletteStore.getInstance(context)
    }

    @After
    fun tearDown() {
        MediaColorPaletteStore.resetInstanceForTests()
        context.deleteDatabase("emre_media_colors.db")
    }

    private fun solidBitmap(width: Int, height: Int, color: Int, accentColor: Int? = null, accentRows: Int = 0): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        if (accentColor != null && accentRows > 0) {
            for (y in 0 until accentRows.coerceAtMost(height)) {
                for (x in 0 until width) {
                    bmp.setPixel(x, y, accentColor)
                }
            }
        }
        return bmp
    }

    @Test
    fun dominantColorMatchesAndTinyAccentDoesNotPolluteSearch() {
        // 98% dark gray + 2% red corner strip should NOT match "red"
        val mostlyGray = solidBitmap(50, 50, Color.rgb(90, 90, 90), accentColor = Color.rgb(230, 30, 30), accentRows = 1)
        val paletteGray = MediaColorPaletteStore.extractPaletteFromBitmap("content://media/1", mostlyGray)
        mostlyGray.recycle()

        assertTrue(paletteGray.colorNames.contains("gray"))
        assertFalse("2% red speck should not match red search", paletteGray.colorNames.contains("red"))

        // 90% sky blue + 10% black border should match "blue" without polluting "black"
        val mostlyBlue = solidBitmap(50, 50, Color.rgb(30, 140, 235), accentColor = Color.BLACK, accentRows = 5)
        val paletteBlue = MediaColorPaletteStore.extractPaletteFromBitmap("content://media/2", mostlyBlue)
        mostlyBlue.recycle()

        assertTrue(paletteBlue.colorNames.contains("blue"))
        assertFalse("10% black edge should not pollute black search", paletteBlue.colorNames.contains("black"))
    }

    @Test
    fun getRankedUrisForColorOrdersStrongerColorDominanceFirst() {
        val strongRed = solidBitmap(40, 40, Color.rgb(225, 40, 40))
        val mediumRed = solidBitmap(40, 40, Color.rgb(240, 240, 240), accentColor = Color.rgb(225, 40, 40), accentRows = 12)

        val palStrong = MediaColorPaletteStore.extractPaletteFromBitmap("content://media/strong_red", strongRed)
        val palMedium = MediaColorPaletteStore.extractPaletteFromBitmap("content://media/medium_red", mediumRed)
        strongRed.recycle()
        mediumRed.recycle()

        store.savePalettesBatch(listOf(palMedium, palStrong))

        val ranked = store.getRankedUrisForColor("red")
        val orderedUris = ranked.keys.toList()
        assertEquals(listOf("content://media/strong_red", "content://media/medium_red"), orderedUris)
        assertTrue(ranked["content://media/strong_red"]!! > ranked["content://media/medium_red"]!!)
    }

    @Test
    fun savePalettesBatchRespectsNotifyFlag() {
        val redBmp = solidBitmap(32, 32, Color.rgb(220, 35, 35))
        val pal = MediaColorPaletteStore.extractPaletteFromBitmap("content://media/red_silent", redBmp)
        redBmp.recycle()

        val beforeSilent = MediaColorEvents.dataVersion.value
        store.savePalettesBatch(listOf(pal), notify = false)
        assertEquals(beforeSilent, MediaColorEvents.dataVersion.value)
        assertTrue(store.getUrisForColor("red").contains("content://media/red_silent"))

        store.savePalettesBatch(listOf(pal), notify = true)
        assertEquals(beforeSilent + 1L, MediaColorEvents.dataVersion.value)
    }
}
