package com.amresalehin.emregallery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.data.*
import com.amresalehin.emregallery.ui.MapPlaceItem
import com.amresalehin.emregallery.ui.PhotoMapUiState
import com.amresalehin.emregallery.ui.computeCustomPlaceBoundingBox
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.osmdroid.util.GeoPoint
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlacesAndMapBehaviorTest {

    private lateinit var context: Context
    private lateinit var searchEngine: SearchEngine
    private lateinit var locationCache: PhotoMapLocationCache
    private lateinit var customPlaceStore: CustomPlaceStore

    private val homePhotoOld = MediaItem(
        id = 101L,
        uri = "content://media/external/images/media/101",
        name = "IMG_HOME_OLD.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1700000000L,
        dateTakenMillis = 1700000000000L,
        sizeBytes = 2048L,
        width = 1920,
        height = 1080,
        relativePath = "DCIM/Camera",
        isVideo = false
    )

    private val homePhotoNew = MediaItem(
        id = 102L,
        uri = "content://media/external/images/media/102",
        name = "IMG_HOME_NEW.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1720000000L,
        dateTakenMillis = 1720000000000L,
        sizeBytes = 2048L,
        width = 1920,
        height = 1080,
        relativePath = "DCIM/Camera",
        isVideo = false
    )

    private val parisPhoto = MediaItem(
        id = 103L,
        uri = "content://media/external/images/media/103",
        name = "IMG_PARIS.jpg",
        mimeType = "image/jpeg",
        dateAddedSeconds = 1715000000L,
        dateTakenMillis = 1715000000000L,
        sizeBytes = 2048L,
        width = 1920,
        height = 1080,
        relativePath = "DCIM/Camera",
        isVideo = false
    )

    private val allMedia = listOf(homePhotoOld, homePhotoNew, parisPhoto)

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        PhotoMapLocationCache.resetInstanceForRestore()
        PlaceLocationResolver.clearInMemoryCache()
        locationCache = PhotoMapLocationCache.getInstance(context)
        locationCache.clearAll()
        customPlaceStore = CustomPlaceStore.getInstance(context)
        customPlaceStore.getPlaces().forEach { customPlaceStore.deletePlace(it.id) }
        searchEngine = SearchEngine(context)
    }

    @After
    fun tearDown() {
        customPlaceStore.getPlaces().forEach { customPlaceStore.deletePlace(it.id) }
        locationCache.clearAll()
        PlaceLocationResolver.clearInMemoryCache()
    }

    @Test
    fun focusingCustomPlaceNeverFiltersOutOtherMapPhotos() {
        val homePoint = GeoPoint(22.5280, 88.3650)
        val parisPoint = GeoPoint(48.8566, 2.3522)
        val homePlace = CustomMapPlace(
            id = "custom_home",
            name = "Home",
            latitude = homePoint.latitude,
            longitude = homePoint.longitude,
            radiusMeters = 500.0
        )
        val parisGeocoded = MapPlaceItem(
            id = "geo_paris",
            name = "Paris",
            subtitle = "Île-de-France, France",
            latitude = parisPoint.latitude,
            longitude = parisPoint.longitude,
            mediaItems = listOf(parisPhoto to parisPoint),
            isCustom = false
        )

        val state = PhotoMapUiState(
            locatedMedia = listOf(
                homePhotoOld to homePoint,
                homePhotoNew to homePoint,
                parisPhoto to parisPoint
            ),
            loading = false,
            customPlaces = listOf(homePlace),
            geocodedPlaces = listOf(parisGeocoded),
            focusedCustomPlaceId = homePlace.id
        )

        // Focusing a custom place must NEVER act as a filter hiding other map photos.
        assertFalse(state.hasActiveFilters)
        assertEquals(3, state.filteredLocatedMedia.size)
        assertEquals(homePlace, state.focusedCustomPlace)

        // Unified Places section exposes both custom places and reverse-geocoded places.
        assertEquals(2, state.allPlaces.size)
        val customItem = state.customPlaceItems.single()
        assertEquals("Home", customItem.name)
        assertEquals(2, customItem.count)
        assertEquals(homePhotoNew.uri, customItem.coverMedia?.uri)
        assertTrue(customItem.isCustom)

        // Custom place bounding box is valid and surrounds the center.
        val bounds = computeCustomPlaceBoundingBox(homePlace)
        assertTrue(bounds.latNorth > homePlace.latitude)
        assertTrue(bounds.latSouth < homePlace.latitude)
        assertTrue(bounds.lonEast > homePlace.longitude)
        assertTrue(bounds.lonWest < homePlace.longitude)
    }

    @Test
    fun persistentGeocodeCacheHydratesAcrossInMemoryReset() {
        val bucket = PlaceLocationResolver.coordinateBucket(48.8566, 2.3522)
        locationCache.saveGeocodeBucket(bucket, "Paris", "Île-de-France, France")

        PlaceLocationResolver.clearInMemoryCache()
        assertNull(PlaceLocationResolver.getCachedPlaceForPoint(48.8566, 2.3522))

        PlaceLocationResolver.hydrateFromDisk(context)
        assertEquals("Paris", PlaceLocationResolver.getCachedPlaceForPoint(48.8566, 2.3522))
        assertEquals("Île-de-France, France", PlaceLocationResolver.getCachedSubtitle(48.8566, 2.3522))
    }

    @Test
    fun customPlacesBehaveLikeReverseGeocodedPlacesAcrossSearch() = runBlocking {
        val homePoint = GeoPoint(22.5280, 88.3650)
        val parisPoint = GeoPoint(48.8566, 2.3522)
        locationCache.save(homePhotoOld.uri, homePoint)
        locationCache.save(homePhotoNew.uri, homePoint)
        locationCache.save(parisPhoto.uri, parisPoint)

        // Seed reverse-geocoded Paris bucket + user-created Home custom place
        val parisBucket = PlaceLocationResolver.coordinateBucket(parisPoint.latitude, parisPoint.longitude)
        locationCache.saveGeocodeBucket(parisBucket, "Paris", "Île-de-France, France")
        PlaceLocationResolver.hydrateFromDisk(context)
        PlaceLocationResolver.bindCachedUriToPlace(parisPhoto.uri, "Paris")

        customPlaceStore.addPlace("Home", homePoint.latitude, homePoint.longitude, 500.0)

        // 1. Discovery Places includes BOTH custom places and reverse-geocoded places
        val discovery = searchEngine.getDiscoveryContent(
            media = allMedia,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        val discoveryPlaceNames = discovery.places.map { it.title }
        assertTrue("Expected custom place 'Home' in discovery places: $discoveryPlaceNames", "Home" in discoveryPlaceNames)
        assertTrue("Expected geocoded place 'Paris' in discovery places: $discoveryPlaceNames", "Paris" in discoveryPlaceNames)

        // 2. Live suggestions suggest custom place as SuggestionType.PLACE
        val suggestions = searchEngine.getLiveSuggestions(
            query = "Hom",
            media = allMedia,
            recentSearches = emptyList(),
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap()
        )
        val homeSuggestion = suggestions.firstOrNull { it.type == SuggestionType.PLACE && it.title == "Home" }
        assertNotNull("Expected PLACE suggestion for custom place 'Home'", homeSuggestion)
        assertEquals("Home", homeSuggestion?.targetFilter?.selectedPlace)

        // 3. Operator autocomplete `place:` suggests both custom and reverse-geocoded places
        val opSuggestions = searchEngine.getLiveSuggestions(
            query = "place:ho",
            media = allMedia,
            recentSearches = emptyList(),
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap()
        )
        assertTrue(opSuggestions.any { it.title.equals("place:Home", ignoreCase = true) })

        // 4. Searching by custom place name returns its photos and dynamic Place chip
        val homeResults = searchEngine.searchMedia(
            query = "Home",
            media = allMedia,
            filter = SearchFilterState(),
            sortMode = null,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(setOf(homePhotoOld.uri, homePhotoNew.uri), homeResults.items.map { it.uri }.toSet())
        assertTrue(homeResults.dynamicChips.any { it.kind == ChipKind.PLACE && it.label == "Home" })

        // 5. Negated exclusion `-Home` excludes custom-place photos just like reverse-geocoded places
        val excludedResults = searchEngine.searchMedia(
            query = "has:place -Home",
            media = allMedia,
            filter = SearchFilterState(),
            sortMode = null,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(listOf(parisPhoto.uri), excludedResults.items.map { it.uri })

        // 6. `has:place` matches both custom-place photos and reverse-geocoded photos
        val hasPlaceResults = searchEngine.searchMedia(
            query = "has:place",
            media = allMedia,
            filter = SearchFilterState(),
            sortMode = null,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(3, hasPlaceResults.items.size)
    }
}
