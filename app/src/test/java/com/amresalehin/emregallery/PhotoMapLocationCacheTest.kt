package com.amresalehin.emregallery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.data.PhotoMapLocationCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.osmdroid.util.GeoPoint
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhotoMapLocationCacheTest {
    private lateinit var cache: PhotoMapLocationCache

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("photo_map_locations.db")
        cache = PhotoMapLocationCache(context)
    }

    @Test
    fun scopedLookupReturnsOnlyRequestedPositiveAndNegativeEntries() {
        cache.save("content://media/with-gps", GeoPoint(28.6139, 77.2090))
        cache.save("content://media/no-gps", null)
        cache.save("content://media/unrequested", GeoPoint(40.7128, -74.0060))

        val result = cache.loadForUris(
            listOf("content://media/with-gps", "content://media/no-gps")
        )

        assertEquals(setOf("content://media/with-gps", "content://media/no-gps"), result.keys)
        val point = result.getValue("content://media/with-gps").point
        assertEquals(28.6139, point!!.latitude, 0.0001)
        assertEquals(77.2090, point.longitude, 0.0001)
        assertNull(result.getValue("content://media/no-gps").point)
        assertFalse(result.containsKey("content://media/unrequested"))
    }

    @Test
    fun singleLookupDistinguishesMissingRowsFromNegativeCacheHits() {
        cache.save("content://media/no-gps", null)

        assertTrue(cache.get("content://media/no-gps") != null)
        assertNull(cache.get("content://media/no-gps")!!.point)
        assertNull(cache.get("content://media/not-cached"))
    }

    @Test
    fun emptyScopedLookupReturnsEmptyResult() {
        assertTrue(cache.loadForUris(emptyList()).isEmpty())
    }
}
