package com.amresalehin.emregallery.navigation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import com.amresalehin.emregallery.gallery.home.HomeScreenGridState

/**
 * Holds composition-scoped scroll and grid state for Home, Albums, and Device Folders.
 * Kept in composition (not SavedStateHandle / rememberSaveable) so navigating within a
 * folder/album and returning from the Viewer preserves scroll position, while every newly
 * opened folder or album always starts cleanly at scroll offset (0, 0).
 */
@Stable
class GalleryScrollStateHolder(
    val homeListState: LazyListState,
    val homeGridState: HomeScreenGridState,
    val albumsListState: LazyListState,
    val albumCollectionListState: LazyListState,
    val albumCollectionGridState: HomeScreenGridState,
    val folderListState: LazyListState,
    val folderGridState: HomeScreenGridState
)

@Composable
fun rememberGalleryScrollStateHolder(navState: GalleryNavigationState): GalleryScrollStateHolder {
    val homeListState = remember { LazyListState() }
    val homeGridState = remember { HomeScreenGridState() }
    val albumsListState = remember { LazyListState() }
    val albumCollectionListState = remember(
        navState.albumFilter,
        navState.albumFilterReturnDestination,
        navState.collectionOpenGeneration
    ) {
        LazyListState(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0)
    }
    val albumCollectionGridState = remember(
        navState.albumFilter,
        navState.albumFilterReturnDestination,
        navState.collectionOpenGeneration
    ) {
        HomeScreenGridState()
    }
    val folderListState = remember(
        navState.albumFilter,
        navState.folderOpenGeneration
    ) {
        LazyListState(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0)
    }
    val folderGridState = remember(
        navState.albumFilter,
        navState.folderOpenGeneration
    ) {
        HomeScreenGridState()
    }
    return remember(
        homeListState,
        homeGridState,
        albumsListState,
        albumCollectionListState,
        albumCollectionGridState,
        folderListState,
        folderGridState
    ) {
        GalleryScrollStateHolder(
            homeListState = homeListState,
            homeGridState = homeGridState,
            albumsListState = albumsListState,
            albumCollectionListState = albumCollectionListState,
            albumCollectionGridState = albumCollectionGridState,
            folderListState = folderListState,
            folderGridState = folderGridState
        )
    }
}
