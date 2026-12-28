package com.amresalehin.emregallery.gallery.home

import com.amresalehin.emregallery.core.catalog.EmreMediaLoader
import com.amresalehin.emregallery.core.catalog.MediaLibraryState
import com.amresalehin.emregallery.core.preferences.EmrePreferencesStateHolder
import com.amresalehin.emregallery.navigation.Destination
import com.amresalehin.emregallery.navigation.EmreNavigationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Coordinates hidden-folder visibility sync and destination-driven full-catalog auto-loading.
 */
internal class EmreCatalogAutoLoadCoordinator(
    private val scope: CoroutineScope,
    private val mediaLoader: EmreMediaLoader,
    private val mediaState: StateFlow<MediaLibraryState>,
    private val navigationState: StateFlow<EmreNavigationState>,
    private val prefsSlices: EmrePreferencesStateHolder
) {
    fun startObserving() {
        observeVisibleHiddenFolders()
        observeDestinationAutoLoad()
    }

    private fun observeVisibleHiddenFolders() {
        scope.launch {
            prefsSlices.general
                .map { it.visibleHiddenFolders }
                .distinctUntilChanged()
                .collect { visibleHiddenFolders ->
                    mediaLoader.setVisibleHiddenFolders(visibleHiddenFolders)
                }
        }
    }

    private fun observeDestinationAutoLoad() {
        scope.launch {
            navigationState
                .map { it.destination }
                .distinctUntilChanged()
                .collect { dest ->
                    mediaLoader.onDestinationChanged(dest)
                }
        }

        scope.launch {
            combine(
                navigationState.map { it.destination }.distinctUntilChanged(),
                mediaState.map { Triple(it.hasMoreMedia, it.isLoadingMoreMedia, it.isHydratingMediaOutline) }
                    .distinctUntilChanged(),
                mediaState.map { it.autoLoadBlockedDestination }.distinctUntilChanged()
            ) { dest, paginationFlags, blockedDest ->
                Triple(dest, paginationFlags, blockedDest)
            }.collect { (dest, paginationFlags, blockedDest) ->
                val (hasMore, isLoadingMore, isHydrating) = paginationFlags
                if (dest in COMPLETE_MEDIA_DESTINATIONS &&
                    hasMore &&
                    !isLoadingMore &&
                    !isHydrating &&
                    blockedDest != dest
                ) {
                    mediaLoader.loadAllMedia(dest)
                }
            }
        }
    }

    private companion object {
        val COMPLETE_MEDIA_DESTINATIONS = setOf(
            Destination.ALBUMS,
            Destination.FAVOURITES,
            Destination.BIN,
            Destination.ARCHIVE,
            Destination.MAP,
            Destination.PEOPLE,
            Destination.CONSTELLATION,
            Destination.VISUAL_GRAPH,
            Destination.IMAGE_TOOLBOX,
            Destination.VIDEO_EDITOR,
            Destination.BATCH_ORGANIZER,
            Destination.DATE_FIXER,
            Destination.DEVICE_FOLDERS,
            Destination.HIDDEN_FOLDERS,
            Destination.ALBUM_CATALOG,
            Destination.TAG_TREE,
            Destination.LIBRARY_OVERVIEW,
            Destination.INDEXING_STATUS,
            Destination.SEARCH
        )
    }
}
