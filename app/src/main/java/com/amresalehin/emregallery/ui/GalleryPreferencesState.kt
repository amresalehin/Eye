package com.amresalehin.emregallery.ui

import androidx.compose.runtime.Immutable
import com.amresalehin.emregallery.LaunchState
import com.amresalehin.emregallery.data.CustomAlbum
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.AiProviderProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@Immutable
data class PresentationOptions(
    val sortOrder: String = "date_desc",
    val groupBy: String = "none",
    val gridColumns: Int = 3,
    val gridStyle: String = "square",
    val listView: Boolean = false
)

@Immutable
data class GeneralPreferencesState(
    val theme: String = "system",
    val lockedFolderPinHash: String? = null,
    val hasCompletedWelcomeFlow: Boolean = LaunchState.welcomeCompleted,
    val visibleHiddenFolders: Set<String> = emptySet(),
    val hiddenFolders: Set<String> = emptySet()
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
    val ppOcrScriptPacks: Set<String> = setOf("en"),
    val model: String = "fast",
    val engine: String = "tesseract",
    val autoIndexEnabled: Boolean = false
)

@Immutable
data class HomeAndCollectionPresentationState(
    val home: PresentationOptions = PresentationOptions(),
    val folderSortOrder: String = "name_asc",
    val albumContent: PresentationOptions = PresentationOptions(gridStyle = "masonry"),
    val folderContent: PresentationOptions = PresentationOptions(gridStyle = "masonry")
)

@Immutable
data class AlbumCataloguePresentationState(
    val sortOrder: String = "name_asc",
    val groupBy: String = "none"
)

/**
 * Domain-scoped preference state slices replacing the former monolithic 50-flow combine.
 * Each screen or overlay collects only its own slice, preventing unrelated preference
 * mutations from recomposing GalleryApp or off-screen persistent subtrees.
 */
class GalleryPreferencesStateHolder(
    prefs: PreferencesRepository,
    scope: CoroutineScope
) {
    val general: StateFlow<GeneralPreferencesState> = combine(
        prefs.theme,
        prefs.lockedFolderPinHash,
        prefs.hasCompletedWelcome,
        prefs.visibleHiddenGalleryFolders,
        prefs.hiddenGalleryFolders
    ) { theme, pinHash, welcomeCompleted, visibleHiddenFolders, hiddenFolders ->
        GeneralPreferencesState(
            theme = theme,
            lockedFolderPinHash = pinHash,
            hasCompletedWelcomeFlow = welcomeCompleted,
            visibleHiddenFolders = visibleHiddenFolders,
            hiddenFolders = hiddenFolders
        )
    }.distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = GeneralPreferencesState()
    )

    val collections: StateFlow<LibraryCollectionsState> = combine(
        combine(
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
        },
        prefs.customAlbums,
        prefs.customTagsMap,
        prefs.customPeopleMap
    ) { base, customAlbums, customTagsMap, customPeopleMap ->
        base.copy(
            customAlbums = customAlbums,
            customTagsMap = customTagsMap,
            customPeopleMap = customPeopleMap
        )
    }.distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = LibraryCollectionsState()
    )

    val customAlbums: StateFlow<List<CustomAlbum>> = collections
        .map { it.customAlbums }
        .distinctUntilChanged()
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val ocr: StateFlow<OcrPreferencesState> = combine(
        combine(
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
        },
        prefs.ocrAutoIndexEnabled
    ) { base, autoIndexEnabled ->
        base.copy(autoIndexEnabled = autoIndexEnabled)
    }.distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = OcrPreferencesState()
    )

    val homeAndCollections: StateFlow<HomeAndCollectionPresentationState> = combine(
        combine(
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
        },
        prefs.folderSortOrder,
        combinePresentationOptions(
            prefs.albumContentSortOrder,
            prefs.albumContentGroupBy,
            prefs.albumContentGridColumns,
            prefs.albumContentGridStyle,
            prefs.albumContentListView
        ),
        combinePresentationOptions(
            prefs.folderContentSortOrder,
            prefs.folderContentGroupBy,
            prefs.folderContentGridColumns,
            prefs.folderContentGridStyle,
            prefs.folderContentListView
        )
    ) { home, folderSortOrder, albumContent, folderContent ->
        HomeAndCollectionPresentationState(
            home = home,
            folderSortOrder = folderSortOrder,
            albumContent = albumContent,
            folderContent = folderContent
        )
    }.distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = HomeAndCollectionPresentationState()
    )

    val search: StateFlow<PresentationOptions> = combinePresentationOptions(
        prefs.searchSortOrder,
        prefs.searchGroupBy,
        prefs.searchGridColumns,
        prefs.searchGridStyle,
        prefs.searchListView
    ).distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PresentationOptions(gridStyle = "masonry")
    )

    val deviceFoldersCatalogue: StateFlow<PresentationOptions> = combinePresentationOptions(
        prefs.deviceFoldersCatalogueSortOrder,
        prefs.deviceFoldersCatalogueGroupBy,
        prefs.deviceFoldersCatalogueGridColumns,
        prefs.deviceFoldersCatalogueGridStyle,
        prefs.deviceFoldersCatalogueListView
    ).distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PresentationOptions(
            sortOrder = "name_asc",
            groupBy = "none",
            gridColumns = 3,
            gridStyle = "square",
            listView = true
        )
    )

    val viewOptions: StateFlow<PresentationOptions> = combinePresentationOptions(
        prefs.viewOptionsSortOrder,
        prefs.viewOptionsGroupBy,
        prefs.viewOptionsGridColumns,
        prefs.viewOptionsGridStyle,
        prefs.viewOptionsListView
    ).distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PresentationOptions(
            sortOrder = "name_asc",
            groupBy = "none",
            gridColumns = 2,
            gridStyle = "square",
            listView = true
        )
    )

    val albumCatalogue: StateFlow<PresentationOptions> = combinePresentationOptions(
        prefs.albumCatalogueSortOrder,
        prefs.albumCatalogueGroupBy,
        prefs.albumCatalogueGridColumns,
        prefs.albumCatalogueGridStyle,
        prefs.albumCatalogueListView
    ).distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PresentationOptions(
            sortOrder = "name_asc",
            groupBy = "none",
            gridColumns = 3,
            gridStyle = "square",
            listView = true
        )
    )

    val tagTree: StateFlow<PresentationOptions> = combinePresentationOptions(
        prefs.tagTreeSortOrder,
        prefs.tagTreeGroupBy,
        prefs.tagTreeGridColumns,
        prefs.tagTreeGridStyle,
        prefs.tagTreeListView
    ).distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PresentationOptions(
            sortOrder = "most_items",
            groupBy = "none",
            gridColumns = 3,
            gridStyle = "square",
            listView = true
        )
    )

    val bin: StateFlow<PresentationOptions> = combinePresentationOptions(
        prefs.binSortOrder,
        prefs.binGroupBy,
        prefs.binGridColumns,
        prefs.binGridStyle,
        prefs.binListView
    ).distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PresentationOptions(
            sortOrder = "date_taken_desc",
            groupBy = "none",
            gridColumns = 2
        )
    )

    val lockedFolder: StateFlow<PresentationOptions> = combinePresentationOptions(
        prefs.lockedFolderSortOrder,
        prefs.lockedFolderGroupBy,
        prefs.lockedFolderGridColumns,
        prefs.lockedFolderGridStyle,
        prefs.lockedFolderListView
    ).distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PresentationOptions(
            sortOrder = "date_taken_desc",
            groupBy = "none",
            gridColumns = 2
        )
    )

    val archive: StateFlow<PresentationOptions> = combinePresentationOptions(
        prefs.archiveSortOrder,
        prefs.archiveGroupBy,
        prefs.archiveGridColumns,
        prefs.archiveGridStyle,
        prefs.archiveListView
    ).distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PresentationOptions(
            sortOrder = "date_taken_desc",
            groupBy = "none",
            gridColumns = 2
        )
    )

    val aiConfig: StateFlow<AiConfig> = prefs.aiConfig
        .distinctUntilChanged()
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = AiConfig()
        )

    val aiProviders: StateFlow<List<AiProviderProfile>?> = prefs.aiProviders
        .distinctUntilChanged()
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = null
        )

    val favourites: StateFlow<PresentationOptions> = combinePresentationOptions(
        prefs.favouritesSortOrder,
        prefs.favouritesGroupBy,
        prefs.favouritesGridColumns,
        prefs.favouritesGridStyle,
        prefs.favouritesListView
    ).distinctUntilChanged().stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = PresentationOptions(
            sortOrder = "date_taken_desc",
            groupBy = "none",
            gridColumns = 2
        )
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
