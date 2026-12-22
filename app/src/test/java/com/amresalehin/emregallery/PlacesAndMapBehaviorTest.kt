package com.amresalehin.emregallery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.data.*
import com.amresalehin.emregallery.ui.MapPlaceItem
import com.amresalehin.emregallery.ui.CustomPlaceEditorState
import com.amresalehin.emregallery.ui.PhotoMapUiState
import com.amresalehin.emregallery.ui.computeCustomPlaceBoundingBox
import com.amresalehin.emregallery.ui.computeRadiusBoundingBox
import com.amresalehin.emregallery.ui.countMediaInRadius
import com.amresalehin.emregallery.ui.formatPlaceRadius
import com.amresalehin.emregallery.ui.radiusMetersToSliderFraction
import com.amresalehin.emregallery.ui.sliderFractionToRadiusMeters
import com.amresalehin.emregallery.ui.stepCustomPlaceRadius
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

    @Test
    fun editingCustomPlaceRelocatesCoordinatesAndUndoRestoresOriginalId() {
        val created = customPlaceStore.addPlace("Home", 22.5280, 88.3650, 500.0)

        val relocated = created.copy(
            name = "New Home",
            latitude = 22.5726,
            longitude = 88.3639,
            radiusMeters = 1200.0
        )
        customPlaceStore.updatePlace(relocated)

        val afterUpdate = customPlaceStore.getPlaces().single()
        assertEquals(created.id, afterUpdate.id)
        assertEquals("New Home", afterUpdate.name)
        assertEquals(22.5726, afterUpdate.latitude, 1e-6)
        assertEquals(88.3639, afterUpdate.longitude, 1e-6)
        assertEquals(1200.0, afterUpdate.radiusMeters, 1e-3)

        customPlaceStore.deletePlace(afterUpdate.id)
        assertTrue(customPlaceStore.getPlaces().isEmpty())

        customPlaceStore.restorePlace(afterUpdate)
        val restored = customPlaceStore.getPlaces().single()
        assertEquals(afterUpdate, restored)
    }

    @Test
    fun radiusHelpersFormatStepScaleAndCountMediaAccurately() {
        assertEquals("50 m", formatPlaceRadius(50.0))
        assertEquals("500 m", formatPlaceRadius(500.0))
        assertEquals("1 km", formatPlaceRadius(1_000.0))
        assertEquals("1.5 km", formatPlaceRadius(1_500.0))
        assertEquals("50 km", formatPlaceRadius(50_000.0))

        // Logarithmic slider covers full CustomPlaceStore range [50 m, 50 km]
        assertEquals(0f, radiusMetersToSliderFraction(CustomPlaceStore.MIN_RADIUS_METERS), 1e-4f)
        assertEquals(1f, radiusMetersToSliderFraction(CustomPlaceStore.MAX_RADIUS_METERS), 1e-4f)
        assertEquals(CustomPlaceStore.MIN_RADIUS_METERS, sliderFractionToRadiusMeters(0f), 1e-3)
        assertEquals(CustomPlaceStore.MAX_RADIUS_METERS, sliderFractionToRadiusMeters(1f), 1e-3)
        val midFraction = radiusMetersToSliderFraction(500.0)
        assertTrue("Expected 500 m to sit in comfortable lower-middle range: $midFraction", midFraction in 0.25f..0.45f)

        // Accessible step buttons traverse presets and clamp at bounds
        assertEquals(50.0, stepCustomPlaceRadius(50.0, increase = false), 1e-3)
        assertEquals(100.0, stepCustomPlaceRadius(50.0, increase = true), 1e-3)
        assertEquals(750.0, stepCustomPlaceRadius(500.0, increase = true), 1e-3)
        assertEquals(400.0, stepCustomPlaceRadius(500.0, increase = false), 1e-3)
        assertEquals(50_000.0, stepCustomPlaceRadius(50_000.0, increase = true), 1e-3)

        // Live match counting and radius bounding box
        val homePoint = GeoPoint(22.5280, 88.3650)
        val parisPoint = GeoPoint(48.8566, 2.3522)
        val located = listOf(homePhotoOld to homePoint, homePhotoNew to homePoint, parisPhoto to parisPoint)
        assertEquals(2, countMediaInRadius(located, homePoint.latitude, homePoint.longitude, 500.0))
        assertEquals(1, countMediaInRadius(located, parisPoint.latitude, parisPoint.longitude, 500.0))

        val bounds = computeRadiusBoundingBox(homePoint.latitude, homePoint.longitude, 250.0)
        assertTrue(bounds.latNorth > homePoint.latitude && bounds.latSouth < homePoint.latitude)
        assertTrue(bounds.lonEast > homePoint.longitude && bounds.lonWest < homePoint.longitude)
    }

    @Test
    fun customPlaceBoxAndNonConvexPolygonMatchingAndRanking() {
        // Box around Ballygunge
        val boxPlace = customPlaceStore.addPlace(
            name = "Campus Box",
            latitude = 22.5280,
            longitude = 88.3650,
            shape = CustomPlaceShape.BOX,
            vertices = listOf(
                PlaceVertex(22.5250, 88.3600),
                PlaceVertex(22.5310, 88.3700)
            )
        )
        assertEquals(CustomPlaceShape.BOX, boxPlace.effectiveShape)
        assertTrue(boxPlace.contains(22.5280, 88.3650))
        assertFalse(boxPlace.contains(22.5350, 88.3650))

        // L-shaped non-convex polygon: covers west & south arms, excludes NE notch (22.538, 88.378)
        val lPoly = customPlaceStore.addPlace(
            name = "L-Shaped Park",
            latitude = 22.5350,
            longitude = 88.3750,
            shape = CustomPlaceShape.POLYGON,
            vertices = listOf(
                PlaceVertex(22.5300, 88.3700),
                PlaceVertex(22.5400, 88.3700),
                PlaceVertex(22.5400, 88.3740),
                PlaceVertex(22.5340, 88.3740),
                PlaceVertex(22.5340, 88.3800),
                PlaceVertex(22.5300, 88.3800)
            )
        )
        assertEquals(CustomPlaceShape.POLYGON, lPoly.effectiveShape)
        assertTrue("Point inside west arm should match", lPoly.contains(22.5370, 88.3720))
        assertTrue("Point inside south arm should match", lPoly.contains(22.5320, 88.3780))
        assertFalse("Point inside concave NE notch must NOT match", lPoly.contains(22.5380, 88.3780))

        // Smaller box nested inside larger 5km circle -> findMatchingPlace must prefer the smaller box
        customPlaceStore.addPlace(
            name = "South Kolkata",
            latitude = 22.5280,
            longitude = 88.3650,
            radiusMeters = 5_000.0,
            shape = CustomPlaceShape.CIRCLE
        )
        val best = customPlaceStore.findMatchingPlace(22.5280, 88.3650)
        assertEquals("Campus Box", best?.name)

        // Bounding box frames polygon vertices cleanly
        val polyBounds = computeCustomPlaceBoundingBox(lPoly)
        assertTrue(polyBounds.latNorth > 22.5400)
        assertTrue(polyBounds.latSouth < 22.5300)
        assertTrue(polyBounds.lonEast > 88.3800)
        assertTrue(polyBounds.lonWest < 88.3700)
    }

    @Test
    fun boxThirdTapAdjustsNearestCornerAndShapeSwitchPreservesDrawing() {
        val initial = CustomPlaceEditorState(
            name = "Campus",
            latitude = 22.53,
            longitude = 88.37,
            shape = CustomPlaceShape.BOX
        )
            .applyBoxTap(PlaceVertex(22.52, 88.36))
            .applyBoxTap(PlaceVertex(22.54, 88.38))
        assertEquals(2, initial.vertices.size)

        // Third tap near the second corner adjusts that corner instead of wiping the box
        val adjusted = initial.applyBoxTap(PlaceVertex(22.545, 88.385))
        assertEquals(2, adjusted.vertices.size)
        assertEquals(22.52, adjusted.vertices[0].latitude, 1e-6)
        assertEquals(22.545, adjusted.vertices[1].latitude, 1e-6)

        // Polygon -> Box preserves bounding corners and switching back restores original polygon
        val poly = CustomPlaceEditorState(
            name = "Park",
            latitude = 22.535,
            longitude = 88.375,
            shape = CustomPlaceShape.POLYGON,
            vertices = listOf(
                PlaceVertex(22.530, 88.370),
                PlaceVertex(22.540, 88.370),
                PlaceVertex(22.540, 88.380),
                PlaceVertex(22.530, 88.380)
            )
        )
        val asBox = poly.switchShape(CustomPlaceShape.BOX)
        assertEquals(CustomPlaceShape.BOX, asBox.shape)
        assertEquals(2, asBox.vertices.size)
        assertEquals(22.530, asBox.vertices[0].latitude, 1e-6)
        assertEquals(22.540, asBox.vertices[1].latitude, 1e-6)
        assertEquals(88.370, asBox.vertices[0].longitude, 1e-6)
        assertEquals(88.380, asBox.vertices[1].longitude, 1e-6)

        val asCircle = asBox.switchShape(CustomPlaceShape.CIRCLE)
        assertTrue(asCircle.vertices.isEmpty())
        val backToPoly = asCircle.switchShape(CustomPlaceShape.POLYGON)
        assertEquals(4, backToPoly.vertices.size)
    }

    @Test
    fun degenerateShapesNeverOutrankRealPlacesAndConcaveLabelPointIsInside() {
        val realCircle = customPlaceStore.addPlace("Real Campus", 22.5300, 88.3700, 1_000.0)
        // Double-tap zero-area box at exact same point
        val tinyBox = customPlaceStore.addPlace(
            name = "Tiny Sliver",
            latitude = 22.5300,
            longitude = 88.3700,
            shape = CustomPlaceShape.BOX,
            vertices = listOf(PlaceVertex(22.5300, 88.3700), PlaceVertex(22.5300, 88.3700))
        )
        assertFalse(tinyBox.hasValidGeometry())
        assertEquals(Double.POSITIVE_INFINITY, tinyBox.estimatedAreaSquareMeters(), 0.0)
        assertEquals(realCircle.id, customPlaceStore.findMatchingPlace(22.5300, 88.3700)?.id)

        // Concave L-shape label point must lie strictly inside the polygon (not in the NE notch)
        val lPoly = customPlaceStore.addPlace(
            name = "L-Shaped Park",
            latitude = 22.5350,
            longitude = 88.3750,
            shape = CustomPlaceShape.POLYGON,
            vertices = listOf(
                PlaceVertex(22.5300, 88.3700),
                PlaceVertex(22.5400, 88.3700),
                PlaceVertex(22.5400, 88.3740),
                PlaceVertex(22.5340, 88.3740),
                PlaceVertex(22.5340, 88.3800),
                PlaceVertex(22.5300, 88.3800)
            )
        )
        val lp = lPoly.labelPoint()
        assertTrue("Label point ($lp) must be inside concave polygon", lPoly.contains(lp.latitude, lp.longitude))
        // Boundary edge hit must deterministically be inside
        assertTrue("Point on polygon edge should be inside", lPoly.contains(22.5350, 88.3700))
    }

    @Test
    fun antimeridianBoxAndPolygonWorkAcross180Degrees() {
        val fijiBox = customPlaceStore.addPlace(
            name = "Fiji Crossing",
            latitude = -17.0,
            longitude = 180.0,
            shape = CustomPlaceShape.BOX,
            vertices = listOf(PlaceVertex(-18.0, 178.5), PlaceVertex(-16.0, -179.0))
        )
        assertTrue(fijiBox.hasValidGeometry())
        assertTrue("Point east of 178.5 should match", fijiBox.contains(-17.0, 179.5))
        assertTrue("Point west of -179.0 should match", fijiBox.contains(-17.0, -179.5))
        assertFalse("Point in Europe must NOT match", fijiBox.contains(-17.0, 10.0))
        val bounds = computeCustomPlaceBoundingBox(fijiBox)
        assertTrue("Antimeridian bbox should have lonWest > lonEast", bounds.lonWest > bounds.lonEast)
    }

    @Test
    fun customPlacesUseStableIdsInSearchAndProtectPersistence() = runBlocking {
        val homePoint = GeoPoint(22.5280, 88.3650)
        val parisPoint = GeoPoint(48.8566, 2.3522)
        locationCache.save(homePhotoOld.uri, homePoint)
        locationCache.save(homePhotoNew.uri, homePoint)
        locationCache.save(parisPhoto.uri, parisPoint)

        val parisBucket = PlaceLocationResolver.coordinateBucket(parisPoint.latitude, parisPoint.longitude)
        locationCache.saveGeocodeBucket(parisBucket, "Paris", "Île-de-France, France")
        PlaceLocationResolver.hydrateFromDisk(context)
        PlaceLocationResolver.bindCachedUriToPlace(parisPhoto.uri, "Paris")

        // Custom place named "Paris" around Kolkata must NOT hide geocoded "Paris"
        val customParis = customPlaceStore.addPlace("Paris", homePoint.latitude, homePoint.longitude, 500.0)
        val emptyPlace = customPlaceStore.addPlace("Empty Spot", 10.0, 10.0, 500.0)

        val discovery = searchEngine.getDiscoveryContent(
            media = allMedia,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertTrue(discovery.places.any { it.id == "custom_place_${customParis.id}" })
        assertTrue(discovery.places.any { it.id == "geo_place_Paris" })
        assertTrue("Zero-photo custom place should appear in discovery", discovery.places.any { it.id == "custom_place_${emptyPlace.id}" })

        // Filtering by customParis ID returns only Kolkata photos inside customParis, NOT geocoded Paris photo
        val filtered = searchEngine.searchMedia(
            query = "",
            media = allMedia,
            filter = SearchFilterState(selectedPlace = "Paris", selectedCustomPlaceId = customParis.id),
            sortMode = null,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(setOf(homePhotoOld.uri, homePhotoNew.uri), filtered.items.map { it.uri }.toSet())

        // NaN radius sanitizes safely; unknown update returns false; backup JSON round-trips
        val nanPlace = customPlaceStore.addPlace("NaN Safe", 22.5, 88.3, Double.NaN)
        assertTrue(nanPlace.radiusMeters.isFinite())
        assertFalse(customPlaceStore.updatePlace(nanPlace.copy(id = "non_existent_id")))

        val exported = customPlaceStore.exportPlacesJson()
        customPlaceStore.deletePlace(nanPlace.id)
        val restoredCount = customPlaceStore.restoreFromBackupJson(exported, replaceExisting = true)
        assertTrue(restoredCount >= 3)
        assertNotNull(customPlaceStore.getPlaceById(nanPlace.id))
    }

    @Test
    fun placeAlbumModeFiltersStrictlyToShapeAndHonorsFilters() {
        val homePoint = GeoPoint(22.5280, 88.3650)
        val nearbyOutside = GeoPoint(22.5400, 88.3650) // ~1.3 km away, inside padded bbox but outside 500m circle
        val homePlace = CustomMapPlace(
            id = "custom_home",
            name = "Home",
            latitude = homePoint.latitude,
            longitude = homePoint.longitude,
            radiusMeters = 500.0
        )
        val state = PhotoMapUiState(
            locatedMedia = listOf(homePhotoOld to homePoint, parisPhoto to nearbyOutside),
            loading = false,
            customPlaces = listOf(homePlace),
            focusedCustomPlaceId = homePlace.id,
            activePlaceAlbumId = homePlace.id,
            visibleBounds = computeCustomPlaceBoundingBox(homePlace)
        )
        assertEquals(listOf(homePhotoOld.uri), state.drawerMedia.map { it.first.uri })
    }
}
