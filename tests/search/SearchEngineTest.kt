package com.amresalehin.emregallery.search

import android.Manifest
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.amresalehin.emregallery.intelligence.ask.AiMediaAnalysis
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.ocr.TesseractOcr
import com.amresalehin.emregallery.people.engine.YoloFaceConstants
import com.amresalehin.emregallery.people.engine.RawFaceDetection
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.people.data.FaceRecognitionSettings
import kotlinx.coroutines.runBlocking
import java.util.Calendar
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.osmdroid.util.GeoPoint
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import com.amresalehin.emregallery.core.catalog.CustomAlbum
import com.amresalehin.emregallery.core.catalog.DominantColorSwatch
import com.amresalehin.emregallery.core.catalog.MediaColorPalette
import com.amresalehin.emregallery.core.catalog.MediaColorPaletteStore
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SearchEngineTest {

    private lateinit var context: Context
    private lateinit var searchEngine: SearchEngine

    private val sampleMedia = listOf(
        MediaItem(
            id = 1L,
            uri = "content://media/external/images/media/1",
            name = "Mount_Everest.jpg",
            mimeType = "image/jpeg",
            dateAddedSeconds = 1700000000L,
            dateTakenMillis = 1700000000000L,
            sizeBytes = 2048L,
            width = 1920,
            height = 1080,
            relativePath = "DCIM/Camera",
            isVideo = false
        ),
        MediaItem(
            id = 2L,
            uri = "content://media/external/images/media/2",
            name = "Mountain_Sunset.mp4",
            mimeType = "video/mp4",
            dateAddedSeconds = 1710000000L,
            dateTakenMillis = 1710000000000L,
            sizeBytes = 10485760L,
            width = 1920,
            height = 1080,
            relativePath = "DCIM/Camera",
            isVideo = true
        ),
        MediaItem(
            id = 3L,
            uri = "content://media/external/images/media/3",
            name = "Beach_Day.jpg",
            mimeType = "image/jpeg",
            dateAddedSeconds = 1690000000L,
            dateTakenMillis = 1690000000000L,
            sizeBytes = 4096L,
            width = 1080,
            height = 1920,
            relativePath = "Pictures/Vacation",
            isVideo = false
        ),
        MediaItem(
            id = 4L,
            uri = "content://media/external/images/media/4",
            name = "Party_Animation.gif",
            mimeType = "image/gif",
            dateAddedSeconds = 1715000000L,
            dateTakenMillis = 1715000000000L,
            sizeBytes = 204800L,
            width = 500,
            height = 500,
            relativePath = "Pictures/Gifs",
            isVideo = false
        )
    )

    private val sampleAlbums = listOf(
        CustomAlbum(
            id = "album_mountains",
            name = "Mountains Trip",
            parentPath = "",
            mediaUris = setOf(
                "content://media/external/images/media/1",
                "content://media/external/images/media/2"
            )
        )
    )

    private val sampleTags = mapOf(
        "content://media/external/images/media/1" to setOf("trekking", "nature"),
        "content://media/external/images/media/3" to setOf("beach", "summer")
    )

    private val samplePeople = mapOf(
        "content://media/external/images/media/1" to setOf("John Doe")
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SearchSettingsStore.reset(context)
        context.deleteDatabase("emre_ai_metadata.db")
        context.deleteDatabase("ocr_search.db")
        context.deleteDatabase("photo_map_locations.db")
        MediaColorPaletteStore.resetInstanceForTests()
        context.deleteDatabase("emre_media_colors.db")
        context.deleteDatabase(ExifMetadataCache.DB_NAME)
        context.getSharedPreferences("photo_map_location_permission_state", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        TesseractOcr.clearCachedResults(context)
        FaceClusterStore.resetInstanceForRestore()
        context.deleteDatabase(FaceClusterStore.DATABASE_NAME)
        searchEngine = SearchEngine(context)
    }

    @Test
    fun testSearchMedia_usesMediaStoreMetadataSnapshot() = runBlocking {
        val indexedItems = sampleMedia.take(2)

        val results = searchEngine.searchMedia(
            query = "Camera",
            media = indexedItems,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )

        assertEquals(2, results.items.size)
        assertTrue(results.items.all { it.relativePath == "DCIM/Camera" })

        // LIKE metacharacters must be treated as literal user input, not wildcards.
        val wildcardResults = searchEngine.searchMedia(
            query = "%",
            media = indexedItems,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertTrue(wildcardResults.items.isEmpty())
    }

    @Test
    fun testLiveSuggestions_searchesCurrentMediaSnapshot() = runBlocking {
        val indexedItem = sampleMedia[0]
        val unindexedMatch = sampleMedia[1].copy(name = "Mount_Unindexed.jpg")
        val suggestions = searchEngine.getLiveSuggestions(
            query = "Mount",
            media = listOf(indexedItem, unindexedMatch),
            recentSearches = emptyList(),
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap()
        )
        val fileSuggestions = suggestions.filter { it.type == SuggestionType.FILE }

        assertEquals(2, fileSuggestions.size)
        assertTrue(fileSuggestions.any { it.title == indexedItem.name })
        assertTrue(fileSuggestions.any { it.title == unindexedMatch.name })
    }

    @Test
    fun testSearchMedia_usesIndexedCustomTagsAndPeople() = runBlocking {
        val item = sampleMedia[0]
        val tagResults = searchEngine.searchMedia(
            query = "trekking",
            media = listOf(item),
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = sampleTags,
            customPeopleMap = samplePeople,
            favourites = emptySet()
        )
        assertEquals(listOf(item.uri), tagResults.items.map { it.uri })

        val personResults = searchEngine.searchMedia(
            query = "John Doe",
            media = listOf(item),
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = sampleTags,
            customPeopleMap = samplePeople,
            favourites = emptySet()
        )
        assertEquals(listOf(item.uri), personResults.items.map { it.uri })

        val infixResults = searchEngine.searchMedia(
            query = "kking",
            media = listOf(item),
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = sampleTags,
            customPeopleMap = samplePeople,
            favourites = emptySet()
        )
        assertEquals(listOf(item.uri), infixResults.items.map { it.uri })
    }

    @Test
    fun testSearchMedia_usesIndexedOcrTextMatches() = runBlocking {
        val item = sampleMedia[2]
        TesseractOcr.saveCachedResult(
            context,
            Uri.parse(item.uri),
            "Everest Base Camp entry permit"
        )

        val results = searchEngine.searchMedia(
            query = "Everest permit",
            media = listOf(item),
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )

        assertEquals(1, results.items.size)
        assertEquals(item.uri, results.items.single().uri)
    }

    @Test
    fun testSearchMedia_usesSqliteForAiMetadataMatches() = runBlocking {
        val item = sampleMedia[2]
        AiMetadataStore(context).saveAnalysis(
            AiMediaAnalysis(
                mediaUri = item.uri,
                title = "Sunset above coastal cliffs",
                description = "Evening light over the shoreline",
                tags = listOf("seaside"),
                suggestedCollection = "Travel"
            )
        )

        val results = searchEngine.searchMedia(
            query = "coastal shoreline",
            media = listOf(item),
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )

        assertEquals(1, results.items.size)
        assertEquals(item.uri, results.items.single().uri)
    }

    @Test
    fun testLiveSuggestions_maxMatchesPerCategory() = runBlocking {
        val query = "Mount"
        val suggestions = searchEngine.getLiveSuggestions(
            query = query,
            media = sampleMedia,
            recentSearches = listOf("Mountain hike"),
            customAlbums = sampleAlbums,
            customTagsMap = sampleTags,
            customPeopleMap = samplePeople
        )

        assertTrue("Should have suggestions for 'Mount'", suggestions.isNotEmpty())

        // Verify max 2 per category rule
        val byType = suggestions.groupBy { it.type }
        for ((type, items) in byType) {
            assertTrue("Category $type must have at most 2 suggestions but had ${items.size}", items.size <= 2)
        }

        // Verify matching items only
        assertTrue("Album suggestion should match query", suggestions.any { it.type == SuggestionType.ALBUM && it.title.contains("Mount") })
        assertTrue("File suggestion should match query", suggestions.any { it.type == SuggestionType.FILE && it.title.contains("Mount") })
    }

    @Test
    fun testSearchMedia_filtersAndMatching() = runBlocking {
        // Query "Mount"
        val results = searchEngine.searchMedia(
            query = "Mount",
            media = sampleMedia,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = sampleAlbums,
            customTagsMap = sampleTags,
            customPeopleMap = samplePeople,
            favourites = emptySet()
        )

        assertEquals("Should match the 2 mountain items", 2, results.items.size)
        assertTrue(results.items.any { it.name == "Mount_Everest.jpg" })
        assertTrue(results.items.any { it.name == "Mountain_Sunset.mp4" })

        // Filter by Videos Only
        val videoResults = searchEngine.searchMedia(
            query = "Mount",
            media = sampleMedia,
            filter = SearchFilterState(mediaType = MediaTypeFilter.VIDEOS),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = sampleAlbums,
            customTagsMap = sampleTags,
            customPeopleMap = samplePeople,
            favourites = emptySet()
        )
        assertEquals(1, videoResults.items.size)
        assertTrue(videoResults.items.first().isVideo)
        assertEquals("Mountain_Sunset.mp4", videoResults.items.first().name)

        // Dynamic chips should include matching album
        assertTrue(results.dynamicChips.any { it.kind == ChipKind.ALBUM && it.label == "Mountains Trip" })
    }

    @Test
    fun testSearchMedia_tagMatching() = runBlocking {
        val results = searchEngine.searchMedia(
            query = "trekking",
            media = sampleMedia,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = sampleAlbums,
            customTagsMap = sampleTags,
            customPeopleMap = samplePeople,
            favourites = emptySet()
        )

        assertEquals(1, results.items.size)
        assertEquals("Mount_Everest.jpg", results.items.first().name)
    }

    @Test
    fun testDiscoveryContent_realEntitiesOnly() = runBlocking {
        val discovery = searchEngine.getDiscoveryContent(
            media = sampleMedia,
            customAlbums = sampleAlbums,
            customTagsMap = sampleTags,
            customPeopleMap = samplePeople,
            favourites = setOf("content://media/external/images/media/1")
        )

        // Non-empty sections exist
        assertTrue(discovery.categories.isNotEmpty())
        assertTrue(discovery.albums.any { it.title == "Mountains Trip" })
        assertTrue(discovery.tags.any { it.title == "trekking" })
        assertTrue(discovery.people.any { it.title == "John Doe" })
    }

    @Test
    fun testDiscoveryContent_usesSelectedFaceEngineAndCountsDistinctPhotos() = runBlocking {
        val store = FaceClusterStore.getInstance(context)
        store.resetClustersOnly()
        val photoOne = sampleMedia[0]
        val photoTwo = sampleMedia[2]
        val video = sampleMedia[1]

        val faceEmbedding = FloatArray(512) { index -> if (index == 0) 1f else 0f }
        val det = RawFaceDetection(0.2f, 0.2f, 0.6f, 0.6f, score = 0.95f, embedding = faceEmbedding)

        // Three YOLO face detections across two photos, plus one on a video.
        // The preview must say "2 photos", not "4 photos".
        store.replaceFacesForMedia(photoOne.uri, listOf(det, det))
        store.replaceFacesForMedia(photoTwo.uri, listOf(det))
        store.replaceFacesForMedia(video.uri, listOf(det))
        store.reclusterAll(distanceThreshold = 0.45)
        val detectedPerson = store.loadVisiblePeopleCached().single()
        store.renamePerson(detectedPerson.id, "Alex Rivera")

        val discovery = searchEngine.getDiscoveryContent(
            media = sampleMedia,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet(),
            faceEngineId = YoloFaceConstants.ENGINE_ID
        )

        val preview = discovery.people.single()
        assertEquals("Alex Rivera", preview.title)
        assertEquals("2 photos", preview.subtitle)
        assertEquals(photoOne.uri, preview.thumbnailUri)
        assertEquals(detectedPerson.id, preview.filterAction?.selectedPersonId)

        val livePersonSuggestion = searchEngine.getLiveSuggestions(
            query = "Alex",
            media = sampleMedia,
            recentSearches = emptyList(),
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            faceEngineId = YoloFaceConstants.ENGINE_ID
        ).single { it.type == SuggestionType.PERSON }
        assertEquals("2 photos", livePersonSuggestion.subtitle)
        assertEquals(detectedPerson.id, livePersonSuggestion.targetFilter?.selectedPersonId)

        val filtered = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(selectedPersonId = detectedPerson.id),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet(),
            faceEngineId = YoloFaceConstants.ENGINE_ID
        )
        // Video Face Matches is enabled by default, so the indexed video face is
        // included while discovery's subtitle remains a photo-only count.
        assertEquals(setOf(photoOne.uri, photoTwo.uri, video.uri), filtered.items.map { it.uri }.toSet())
        assertEquals(1, filtered.items.count { it.isVideo })

        // Disabling the source removes video detections without changing photo matches.
        val photoOnlyFiltered = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(selectedPersonId = detectedPerson.id),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet(),
            faceEngineId = YoloFaceConstants.ENGINE_ID,
            searchSettings = SearchSettings(includeVideoFaces = false)
        )
        assertEquals(setOf(photoOne.uri, photoTwo.uri), photoOnlyFiltered.items.map { it.uri }.toSet())
        assertTrue(photoOnlyFiltered.items.none { it.isVideo })
    }

    @Test
    fun testDiscoveryContent_matchesAlbumsFaceCardForSingleFaceClusters() = runBlocking {
        val store = FaceClusterStore.getInstance(context)
        store.resetClustersOnly()
        val item = sampleMedia[0]
        val embedding = FloatArray(512) { index -> if (index == 0) 1f else 0f }
        FaceRecognitionSettings.setMinGroupFaces(context, YoloFaceConstants.ENGINE_ID, 1)
        store.replaceFacesForMedia(item.uri, listOf(RawFaceDetection(0.2f, 0.2f, 0.6f, 0.6f, score = 0.95f, embedding = embedding)))
        store.reclusterAll(distanceThreshold = 0.45)
        val albumCardPerson = store.loadVisiblePeopleCached().single()

        val discovery = searchEngine.getDiscoveryContent(
            media = sampleMedia,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet(),
            faceEngineId = YoloFaceConstants.ENGINE_ID
        )

        val searchPerson = discovery.people.single { it.id == albumCardPerson.id }
        assertEquals(albumCardPerson.displayName.takeIf { albumCardPerson.isNamed }.orEmpty(), searchPerson.title)
        assertEquals(albumCardPerson.portraitUri ?: albumCardPerson.sampleUri, searchPerson.thumbnailUri)
        assertEquals(albumCardPerson.portraitFaceIndex, searchPerson.personFaceIndex)
        assertEquals(albumCardPerson.engineId, searchPerson.personEngineId)
        assertEquals(albumCardPerson.id, searchPerson.filterAction?.selectedPersonId)
        // The optional subtitle reports distinct photos, not face detections.
        assertEquals("1 photo", searchPerson.subtitle)
    }

    @Test
    fun testDiscoveryContent_keepsAlbumFaceCardPeopleWithoutSearchMediaIndexEntries() = runBlocking {
        val store = FaceClusterStore.getInstance(context)
        store.resetClustersOnly()
        val item = sampleMedia[0]
        val embedding = FloatArray(512) { index -> if (index == 0) 1f else 0f }
        FaceRecognitionSettings.setMinGroupFaces(context, YoloFaceConstants.ENGINE_ID, 1)
        store.replaceFacesForMedia(item.uri, listOf(RawFaceDetection(0.2f, 0.2f, 0.6f, 0.6f, score = 0.95f, embedding = embedding)))
        store.reclusterAll(distanceThreshold = 0.45)
        val albumCardPerson = store.loadVisiblePeopleCached().single()

        // Search media can be filtered independently of the face card's database.
        // The Albums card does not require a second media-index match to show a person.
        val discovery = searchEngine.getDiscoveryContent(
            media = listOf(sampleMedia[1]), // only a video; no visible-photo index entry
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet(),
            faceEngineId = YoloFaceConstants.ENGINE_ID
        )

        assertTrue(discovery.people.any { it.id == albumCardPerson.id })
    }

    @Test
    fun testDiscoveryContent_separatesDeviceFoldersFromCustomAlbums() = runBlocking {
        val discovery = searchEngine.getDiscoveryContent(
            media = sampleMedia,
            customAlbums = sampleAlbums,
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )

        assertEquals(listOf("Mountains Trip"), discovery.albums.map { it.title })
        assertTrue(discovery.albums.none { it.id.startsWith("folder_") })
        assertTrue(discovery.folders.any {
            it.id == "folder_DCIM/Camera" && it.title == "Camera"
        })
        assertTrue(discovery.folders.any {
            it.id == "folder_Pictures/Vacation" && it.title == "Vacation"
        })
        assertTrue(discovery.folders.any {
            it.id == "folder_Pictures/Gifs" && it.title == "Gifs"
        })
    }

    @Test
    fun testSearchMedia_folderFilterUsesExactPathAndDescendants() = runBlocking {
        val collidingFolderItem = sampleMedia[0].copy(
            id = 5L,
            uri = "content://media/external/images/media/5",
            name = "Different_Camera.jpg",
            relativePath = "Pictures/Camera"
        )
        val nestedFolderItem = sampleMedia[0].copy(
            id = 6L,
            uri = "content://media/external/images/media/6",
            name = "Nested_Camera.jpg",
            relativePath = "DCIM/Camera/Edited"
        )
        val media = sampleMedia + collidingFolderItem + nestedFolderItem

        val results = searchEngine.searchMedia(
            query = "",
            media = media,
            filter = SearchFilterState(selectedAlbumId = "folder:DCIM/Camera"),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )

        assertEquals(3, results.items.size)
        assertTrue(results.items.all {
            val path = it.relativePath.trim().trim('/')
            path.equals("DCIM/Camera", ignoreCase = true) ||
                path.startsWith("DCIM/Camera/", ignoreCase = true)
        })
        assertFalse(results.items.any { it.relativePath == "Pictures/Camera" })
    }

    @Test
    fun testSearchMedia_mediaTypeFilters_imagesVideosGifs() = runBlocking {
        // 1. Photos / Images filter
        val imageResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(mediaType = MediaTypeFilter.PHOTOS),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        // Mount_Everest.jpg and Beach_Day.jpg (Party_Animation.gif and Mountain_Sunset.mp4 excluded)
        assertEquals(2, imageResults.items.size)
        assertTrue(imageResults.items.all { !it.isVideo && it.name.endsWith(".jpg") })

        // 2. Videos filter
        val videoResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(mediaType = MediaTypeFilter.VIDEOS),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(1, videoResults.items.size)
        assertEquals("Mountain_Sunset.mp4", videoResults.items.first().name)

        // 3. Gifs filter
        val gifResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(mediaType = MediaTypeFilter.GIFS),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(1, gifResults.items.size)
        assertEquals("Party_Animation.gif", gifResults.items.first().name)
    }

    @Test
    fun testSearchMedia_gpsFilters() = runBlocking {
        shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        val locationCache = PhotoMapLocationCache(context)
        locationCache.prepareForMediaLocationPermission(context)
        locationCache.save("content://media/external/images/media/1", GeoPoint(27.9881, 86.9250))
        locationCache.save("content://media/external/images/media/3", null)

        val gpsResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(gpsFilter = GpsFilter.HAS_GPS),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertTrue(gpsResults.items.any { it.uri == "content://media/external/images/media/1" })
        assertFalse(gpsResults.items.any { it.uri == "content://media/external/images/media/3" })

        val noGpsResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(gpsFilter = GpsFilter.NO_GPS),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertTrue(noGpsResults.items.any { it.uri == "content://media/external/images/media/3" })
        assertTrue(noGpsResults.items.any { it.uri == "content://media/external/images/media/2" })
        assertFalse(noGpsResults.items.any { it.uri == "content://media/external/images/media/1" })
    }

    @Test
    fun gpsFiltersDoNotClassifyRedactedMetadataWithoutPermission() = runBlocking {
        shadowOf(context as Application).denyPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        val locationCache = PhotoMapLocationCache(context)
        locationCache.save("content://media/external/images/media/3", null)

        val results = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(gpsFilter = GpsFilter.NO_GPS),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )

        assertEquals(sampleMedia.size, results.items.size)
        assertTrue(locationCache.loadAll().containsKey("content://media/external/images/media/3"))
    }

    @Test
    fun grantingMediaLocationPermissionInvalidatesOldNegativeCacheEntries() {
        val locationCache = PhotoMapLocationCache(context)
        val uri = "content://media/external/images/media/3"
        locationCache.save(uri, null)
        assertTrue(locationCache.loadAll().containsKey(uri))

        shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        assertTrue(locationCache.prepareForMediaLocationPermission(context))

        assertFalse(locationCache.loadAll().containsKey(uri))
    }

    @Test
    fun testSearchMedia_ocrTextFilters() = runBlocking {
        TesseractOcr.saveCachedResult(context, Uri.parse("content://media/external/images/media/1"), "Welcome to Everest Base Camp")

        val textResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(ocrTextFilter = OcrTextFilter.HAS_TEXT),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertTrue(textResults.items.any { it.uri == "content://media/external/images/media/1" })
        assertFalse(textResults.items.any { it.uri == "content://media/external/images/media/3" })

        val withoutTextResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(ocrTextFilter = OcrTextFilter.NO_TEXT),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertTrue(withoutTextResults.items.any { it.uri == "content://media/external/images/media/3" })
        assertFalse(withoutTextResults.items.any { it.uri == "content://media/external/images/media/1" })
    }

    @Test
    fun testSearchMedia_faceFilters() = runBlocking {
        // media/1 has John Doe in samplePeople
        val faceResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(faceFilter = FaceFilter.HAS_FACE),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = samplePeople,
            favourites = emptySet()
        )
        assertTrue(faceResults.items.any { it.uri == "content://media/external/images/media/1" })
        assertFalse(faceResults.items.any { it.uri == "content://media/external/images/media/3" })

        val noFaceResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(faceFilter = FaceFilter.NO_FACE),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = samplePeople,
            favourites = emptySet()
        )
        assertTrue(noFaceResults.items.any { it.uri == "content://media/external/images/media/3" })
        assertFalse(noFaceResults.items.any { it.uri == "content://media/external/images/media/1" })
    }

    private fun timestampFor(year: Int, month1Based: Int, day: Int): Long {
        return Calendar.getInstance().apply {
            set(year, month1Based - 1, day, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun testPowerSearch_yearMonthCombinedAndTagOperators() = runBlocking {
        val mar2026Book = sampleMedia[0].copy(
            id = 101L,
            uri = "content://media/external/images/media/101",
            name = "Reading_Notes.jpg",
            dateTakenMillis = timestampFor(2026, 3, 14),
            sizeBytes = 6L * 1024L * 1024L,
            width = 1080,
            height = 1920
        )
        val apr2026Video = sampleMedia[1].copy(
            id = 102L,
            uri = "content://media/external/images/media/102",
            name = "Spring_Walk.mp4",
            dateTakenMillis = timestampFor(2026, 4, 8),
            durationMillis = 45_000L,
            sizeBytes = 12L * 1024L * 1024L,
            isVideo = true
        )
        val mar2025Photo = sampleMedia[2].copy(
            id = 103L,
            uri = "content://media/external/images/media/103",
            name = "Old_March.jpg",
            dateTakenMillis = timestampFor(2025, 3, 22),
            sizeBytes = 200L * 1024L
        )
        val library = listOf(mar2026Book, apr2026Video, mar2025Photo)
        val tags = mapOf(mar2026Book.uri to setOf("book", "study"))

        // year:2026 -> both 2026 items
        val year2026 = searchEngine.searchMedia(
            query = "year:2026",
            media = library,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = tags,
            customPeopleMap = emptyMap(),
            favourites = setOf(mar2026Book.uri)
        )
        assertEquals(setOf(mar2026Book.uri, apr2026Video.uri), year2026.items.map { it.uri }.toSet())

        // month: mar -> both March items (2026 & 2025)
        val monthMar = searchEngine.searchMedia(
            query = "month: mar",
            media = library,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = tags,
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(setOf(mar2026Book.uri, mar2025Photo.uri), monthMar.items.map { it.uri }.toSet())

        // year:2026, month: mar -> only March 2026
        val mar2026 = searchEngine.searchMedia(
            query = "year:2026, month: mar",
            media = library,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = tags,
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(listOf(mar2026Book.uri), mar2026.items.map { it.uri })
        assertEquals("Year: 2026 · Month: Mar", mar2026.parsedSummary)

        // tag: book -> matches custom tag
        val tagBook = searchEngine.searchMedia(
            query = "tag: book",
            media = library,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = tags,
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(listOf(mar2026Book.uri), tagBook.items.map { it.uri })

        // Negation, size, duration, orientation, favorite
        val nonVideo2026 = searchEngine.searchMedia(
            query = "year:2026 -type:video is:portrait is:fav size:>5mb",
            media = library,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = tags,
            customPeopleMap = emptyMap(),
            favourites = setOf(mar2026Book.uri)
        )
        assertEquals(listOf(mar2026Book.uri), nonVideo2026.items.map { it.uri })

        val longVideo = searchEngine.searchMedia(
            query = "type:video duration:>30s",
            media = library,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = tags,
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(listOf(apr2026Video.uri), longVideo.items.map { it.uri })
    }

    @Test
    fun testPowerSearch_tagMatchesAiTagsAndLiveAutocompleteSuggestsValues() = runBlocking {
        val item = sampleMedia[0].copy(
            dateTakenMillis = timestampFor(2026, 3, 10)
        )
        AiMetadataStore(context).saveAnalysis(
            AiMediaAnalysis(
                mediaUri = item.uri,
                title = "Hardcover novel on desk",
                description = "Open pages on a wooden table",
                tags = listOf("book", "reading"),
                suggestedCollection = "Library"
            )
        )

        val aiTagResults = searchEngine.searchMedia(
            query = "tag: book",
            media = listOf(item),
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(listOf(item.uri), aiTagResults.items.map { it.uri })

        val monthSuggestions = searchEngine.getLiveSuggestions(
            query = "year:2026, month: m",
            media = listOf(item),
            recentSearches = emptyList(),
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap()
        )
        assertTrue(monthSuggestions.any { it.type == SuggestionType.OPERATOR && it.targetQuery == "year:2026, month:mar" })
    }

    @Test
    fun testPowerSearch_exifRatioTimeSourceRegexSortAndLimit() = runBlocking {
        val goldenSony = sampleMedia[0].copy(
            id = 201L,
            uri = "content://media/external/images/media/201",
            name = "DSC01234_EDIT.jpg",
            relativePath = "DCIM/Camera",
            dateTakenMillis = Calendar.getInstance().apply {
                set(2026, Calendar.MARCH, 15, 18, 15, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis,
            sizeBytes = 8L * 1024L * 1024L,
            width = 3840,
            height = 2160
        )
        val nightWhatsApp = sampleMedia[1].copy(
            id = 202L,
            uri = "content://media/external/images/media/202",
            name = "IMG-20260710-WA0001.jpg",
            relativePath = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
            dateTakenMillis = Calendar.getInstance().apply {
                set(2026, Calendar.JULY, 10, 23, 30, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis,
            sizeBytes = 2L * 1024L * 1024L,
            width = 1080,
            height = 1920,
            isVideo = false
        )
        val library = listOf(goldenSony, nightWhatsApp)

        val exifCache = ExifMetadataCache.getInstance(context)
        exifCache.saveEntry(
            ExifMetadataCache.CachedExif(
                mediaUri = goldenSony.uri,
                make = "Sony",
                model = "ILCE-7M4",
                lens = "FE 50mm F1.4 GM",
                iso = 100,
                aperture = 1.4,
                shutterSeconds = 1.0 / 1000.0,
                focalLengthMm = 50.0,
                focalLength35mm = 50,
                flashFired = false,
                software = "Adobe Lightroom",
                hasExif = true
            ),
            sizeBytes = goldenSony.sizeBytes,
            dateModifiedSeconds = goldenSony.dateModifiedSeconds
        )

        val exifMatch = searchEngine.searchMedia(
            query = "camera:sony, lens:50mm, iso:low, aperture:<=2.0, shutter:fast, focal:50mm, flash:off, software:lightroom, ratio:16:9, time:golden, quarter:q1, is:edited",
            media = library,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(listOf(goldenSony.uri), exifMatch.items.map { it.uri })

        val waNightMatch = searchEngine.searchMedia(
            query = "source:whatsapp, season:monsoon, time:night, ratio:9:16, regex:WA\\d+",
            media = library,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(listOf(nightWhatsApp.uri), waNightMatch.items.map { it.uri })

        val sortedLimited = searchEngine.searchMedia(
            query = "year:2026 sort:largest limit:1",
            media = library,
            filter = SearchFilterState(),
            sortMode = SearchSortMode.RELEVANCE,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet()
        )
        assertEquals(listOf(goldenSony.uri), sortedLimited.items.map { it.uri })
    }

    @Test
    fun selectedColorFilterAndColorOperatorPreserveDominanceRankingOverDefaultDateSort() = runBlocking {
        // Older photo has 0.90 red coverage; newer photo has 0.25 red coverage.
        val olderStrongRed = sampleMedia[2] // dateTakenMillis = 1690000000000L
        val newerWeakRed = sampleMedia[0]   // dateTakenMillis = 1700000000000L
        val colorStore = MediaColorPaletteStore.getInstance(context)
        colorStore.savePalettesBatch(
            listOf(
                MediaColorPalette(
                    mediaUri = olderStrongRed.uri,
                    swatches = listOf(DominantColorSwatch(0xFFE53935.toInt(), "red", 0.90f)),
                    colorNames = setOf("red")
                ),
                MediaColorPalette(
                    mediaUri = newerWeakRed.uri,
                    swatches = listOf(DominantColorSwatch(0xFFE53935.toInt(), "red", 0.25f)),
                    colorNames = setOf("red")
                )
            ),
            notify = false
        )

        val chipResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(selectedColor = "red"),
            sortMode = null,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet(),
            sortOrder = "date_desc",
            includeHeavyEnrichment = true
        )
        assertEquals(listOf(olderStrongRed.uri, newerWeakRed.uri), chipResults.items.map { it.uri })
        assertTrue(chipResults.matchCategoriesByUri[olderStrongRed.uri]?.contains(SearchMatchCategory.COLOR) == true)

        val operatorResults = searchEngine.searchMedia(
            query = "color:red",
            media = sampleMedia,
            filter = SearchFilterState(),
            sortMode = null,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet(),
            sortOrder = "date_desc",
            includeHeavyEnrichment = true
        )
        assertEquals(listOf(olderStrongRed.uri, newerWeakRed.uri), operatorResults.items.map { it.uri })

        // Unknown selectedColor key must return empty instead of silently returning the whole library.
        val unknownColorResults = searchEngine.searchMedia(
            query = "",
            media = sampleMedia,
            filter = SearchFilterState(selectedColor = "ultraviolet_nonexistent"),
            sortMode = null,
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap(),
            favourites = emptySet(),
            sortOrder = "date_desc",
            includeHeavyEnrichment = true
        )
        assertTrue(unknownColorResults.items.isEmpty())
    }

    @Test
    fun colorOperatorSuggestionsExposeKeyAndNamedColors() = runBlocking {
        val keySuggestions = searchEngine.getLiveSuggestions(
            query = "col",
            media = sampleMedia,
            recentSearches = emptyList(),
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap()
        )
        assertTrue(
            "Expected color: operator key suggestion",
            keySuggestions.any { it.type == SuggestionType.OPERATOR && it.targetQuery == "color:" }
        )

        val valueSuggestions = searchEngine.getLiveSuggestions(
            query = "color:bl",
            media = sampleMedia,
            recentSearches = emptyList(),
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap()
        )
        val targets = valueSuggestions.mapNotNull { it.targetQuery }
        assertTrue("Expected color:blue suggestion", "color:blue" in targets)
        assertTrue("Expected color:black suggestion", "color:black" in targets)
    }

    @Test
    fun prewarmSnapshotAndLiveColorSuggestionsWorkCleanly() = runBlocking {
        searchEngine.prewarmSnapshot(sampleMedia)
        val instant = searchEngine.getInstantDiscoveryContent(
            media = sampleMedia,
            customAlbums = sampleAlbums,
            customTagsMap = sampleTags,
            favourites = setOf(sampleMedia.first().uri)
        )
        assertTrue(instant.folders.isNotEmpty())
        assertTrue(instant.categories.any { it.id == "cat_photos" && it.itemCount == 2 })
        assertTrue(instant.categories.any { it.id == "cat_videos" && it.itemCount == 1 })
        assertTrue(instant.categories.any { it.id == "cat_favs" && it.itemCount == 1 })

        val colorSuggestions = searchEngine.getLiveSuggestions(
            query = "blue",
            media = sampleMedia,
            recentSearches = emptyList(),
            customAlbums = emptyList(),
            customTagsMap = emptyMap(),
            customPeopleMap = emptyMap()
        )
        assertTrue(
            "Expected instant color filter suggestion for 'blue'",
            colorSuggestions.any {
                it.type == SuggestionType.OPERATOR &&
                    it.targetFilter?.selectedColor == "blue"
            }
        )
    }
}
