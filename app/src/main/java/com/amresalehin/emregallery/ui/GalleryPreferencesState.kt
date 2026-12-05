package com.amresalehin.emregallery.ui

import androidx.compose.runtime.Immutable
import com.amresalehin.emregallery.LaunchState
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.PreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

@Immutable
data class PresentationOptions(
    val sortOrder: String = "date_desc",
    val groupBy: String = "day",
    val gridColumns: Int = 3,
    val gridStyle: String = "square",
    val listView: Boolean = false
)

@Immutable
data class LibraryCollectionsState(
    val favourites: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
    val inBin: Set<String> = emptySet(),
    val archive: Set<String> = emptySet(),
    val recentSearches: List<String> = emptyList(),
    val customAlbums: List<CustomAlbum> = emptyList(),
    val customTagsMap: Map<String, Set<String>> = emptyMap(),
    val customPeopleMap: Map<String, Set<String>> = emptyMap()
)

@Immutable
data class OcrPreferencesState(
    val languages: Set<String> = setOf("eng"),
    val mlKitLanguages: Set<String> = setOf("latin"),
    val ppOcrScriptPacks: Set<String> = setOf("latin"),
    val model: String = "fast",
    val engine: String = "tesseract",
    val autoIndexEnabled: Boolean = false
)

@Immutable
data class GalleryPresentationPreferences(
    val home: PresentationOptions = PresentationOptions(),
    val folderSortOrder: String = "name_asc",
    val deviceFoldersCatalogue: PresentationOptions = PresentationOptions(
        sortOrder = "name_asc",
        groupBy = "initial",
        gridColumns = 3,
        gridStyle = "square",
        listView = true
    ),
    val albumCatalogueSortOrder: String = "name_asc",
    val albumCatalogueGroupBy: String = "initial",
    val search: PresentationOptions = PresentationOptions(gridStyle = "masonry"),
    val albumContent: PresentationOptions = PresentationOptions(gridStyle = "masonry"),
    val folderContent: PresentationOptions = PresentationOptions(gridStyle = "masonry"),
    val bin: PresentationOptions = PresentationOptions(
        sortOrder = "date_taken_desc",
        groupBy = "none",
        gridColumns = 2
    ),
    val lockedFolder: PresentationOptions = PresentationOptions(
        sortOrder = "date_taken_desc",
        groupBy = "none",
        gridColumns = 2
    ),
    val archive: PresentationOptions = PresentationOptions(
        sortOrder = "date_taken_desc",
        groupBy = "none",
        gridColumns = 2
    ),
    val favourites: PresentationOptions = PresentationOptions(
        sortOrder = "date_taken_desc",
        groupBy = "none",
        gridColumns = 2
    )
)

@Immutable
data class GalleryPreferencesState(
    val theme: String = "system",
    val lockedFolderPinHash: String? = null,
    val hasCompletedWelcomeFlow: Boolean = LaunchState.welcomeCompleted,
    val collections: LibraryCollectionsState = LibraryCollectionsState(),
    val ocr: OcrPreferencesState = OcrPreferencesState(),
    val presentation: GalleryPresentationPreferences = GalleryPresentationPreferences()
)

fun observeGalleryPreferencesState(
    prefs: PreferencesRepository,
    scope: CoroutineScope
): StateFlow<GalleryPreferencesState> {
    val collectionsPart1 = combine(
        prefs.favourites,
        prefs.hidden,
        prefs.bin,
        prefs.archive,
        prefs.recentSearches
    ) { favourites, hidden, inBin, archive, recentSearches ->
        LibraryCollectionsState(
            favourites = favourites,
            hidden = hidden,
            inBin = inBin,
            archive = archive,
            recentSearches = recentSearches
        )
    }

    val collectionsFlow = combine(
        collectionsPart1,
        prefs.customAlbums,
        prefs.customTagsMap,
        prefs.customPeopleMap
    ) { base, customAlbums, customTagsMap, customPeopleMap ->
        base.copy(
            customAlbums = customAlbums,
            customTagsMap = customTagsMap,
            customPeopleMap = customPeopleMap
        )
    }

    val ocrBaseFlow = combine(
        prefs.ocrLanguages,
        prefs.mlKitLanguages,
        prefs.ppOcrScriptPacks,
        prefs.ocrModel,
        prefs.ocrEngine
    ) { languages, mlKitLanguages, ppOcrScriptPacks, model, engine ->
        OcrPreferencesState(
            languages = languages,
            mlKitLanguages = mlKitLanguages,
            ppOcrScriptPacks = ppOcrScriptPacks,
            model = model,
            engine = engine
        )
    }
    val ocrFlow = combine(ocrBaseFlow, prefs.ocrAutoIndexEnabled) { base, autoIndexEnabled ->
        base.copy(autoIndexEnabled = autoIndexEnabled)
    }

    val homePresentationFlow = combine(
        prefs.sortOrder,
        prefs.groupBy,
        prefs.gridColumns,
        prefs.gridStyle
    ) { sortOrder, groupBy, gridColumns, gridStyle ->
        PresentationOptions(
            sortOrder = sortOrder,
            groupBy = groupBy,
            gridColumns = gridColumns,
            gridStyle = normalizeHomeGridStyle(gridStyle),
            listView = false
        )
    }

    val deviceFoldersCatalogueFlow = combinePresentationOptions(
        prefs.deviceFoldersCatalogueSortOrder,
        prefs.deviceFoldersCatalogueGroupBy,
        prefs.deviceFoldersCatalogueGridColumns,
        prefs.deviceFoldersCatalogueGridStyle,
        prefs.deviceFoldersCatalogueListView
    )
    val searchFlow = combinePresentationOptions(
        prefs.searchSortOrder,
        prefs.searchGroupBy,
        prefs.searchGridColumns,
        prefs.searchGridStyle,
        prefs.searchListView
    )
    val albumContentFlow = combinePresentationOptions(
        prefs.albumContentSortOrder,
        prefs.albumContentGroupBy,
        prefs.albumContentGridColumns,
        prefs.albumContentGridStyle,
        prefs.albumContentListView
    )
    val folderContentFlow = combinePresentationOptions(
        prefs.folderContentSortOrder,
        prefs.folderContentGroupBy,
        prefs.folderContentGridColumns,
        prefs.folderContentGridStyle,
        prefs.folderContentListView
    )
    val binFlow = combinePresentationOptions(
        prefs.binSortOrder,
        prefs.binGroupBy,
        prefs.binGridColumns,
        prefs.binGridStyle,
        prefs.binListView
    )
    val lockedFolderFlow = combinePresentationOptions(
        prefs.lockedFolderSortOrder,
        prefs.lockedFolderGroupBy,
        prefs.lockedFolderGridColumns,
        prefs.lockedFolderGridStyle,
        prefs.lockedFolderListView
    )
    val archiveFlow = combinePresentationOptions(
        prefs.archiveSortOrder,
        prefs.archiveGroupBy,
        prefs.archiveGridColumns,
        prefs.archiveGridStyle,
        prefs.archiveListView
    )
    val favouritesFlow = combinePresentationOptions(
        prefs.favouritesSortOrder,
        prefs.favouritesGroupBy,
        prefs.favouritesGridColumns,
        prefs.favouritesGridStyle,
        prefs.favouritesListView
    )

    val presentationPart1 = combine(
        homePresentationFlow,
        prefs.folderSortOrder,
        deviceFoldersCatalogueFlow,
        prefs.albumCatalogueSortOrder,
        prefs.albumCatalogueGroupBy
    ) { home, folderSortOrder, deviceFolders, albumCatSort, albumCatGroup ->
        GalleryPresentationPreferences(
            home = home,
            folderSortOrder = folderSortOrder,
            deviceFoldersCatalogue = deviceFolders,
            albumCatalogueSortOrder = albumCatSort,
            albumCatalogueGroupBy = albumCatGroup
        )
    }

    val presentationPart2 = combine(
        searchFlow,
        albumContentFlow,
        folderContentFlow,
        binFlow,
        lockedFolderFlow
    ) { search, albumContent, folderContent, bin, lockedFolder ->
        Triple(search, albumContent, Triple(folderContent, bin, lockedFolder))
    }

    val presentationFlow = combine(
        presentationPart1,
        presentationPart2,
        archiveFlow,
        favouritesFlow
    ) { part1, part2, archive, favourites ->
        part1.copy(
            search = part2.first,
            albumContent = part2.second,
            folderContent = part2.third.first,
            bin = part2.third.second,
            lockedFolder = part2.third.third,
            archive = archive,
            favourites = favourites
        )
    }

    val generalFlow = combine(
        prefs.theme,
        prefs.lockedFolderPinHash,
        prefs.hasCompletedWelcome
    ) { theme, pinHash, welcomeCompleted ->
        Triple(theme, pinHash, welcomeCompleted)
    }

    return combine(
        generalFlow,
        collectionsFlow,
        ocrFlow,
        presentationFlow
    ) { general, collections, ocr, presentation ->
        GalleryPreferencesState(
            theme = general.first,
            lockedFolderPinHash = general.second,
            hasCompletedWelcomeFlow = general.third,
            collections = collections,
            ocr = ocr,
            presentation = presentation
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = GalleryPreferencesState()
    )
}

private fun combinePresentationOptions(
    sortOrder: Flow<String>,
    groupBy: Flow<String>,
    gridColumns: Flow<Int>,
    gridStyle: Flow<String>,
    listView: Flow<Boolean>
): Flow<PresentationOptions> = combine(
    sortOrder,
    groupBy,
    gridColumns,
    gridStyle,
    listView
) { sort, group, cols, style, list ->
    PresentationOptions(
        sortOrder = sort,
        groupBy = group,
        gridColumns = cols,
        gridStyle = style,
        listView = list
    )
}
