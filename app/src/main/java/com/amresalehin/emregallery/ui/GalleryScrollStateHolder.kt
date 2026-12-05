package com.amresalehin.emregallery.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember

/**
 * Holds composition-scoped scroll and grid state for Home, Albums, and Device Folders.
 * Kept in composition (not SavedStateHandle) so navigating within the session preserves
 * scroll positions while fresh launches start at the top.
 */
@Stable
class GalleryScrollStateHolder(
    val homeListState: LazyListState,
    val homeGridState: HomeScreenGridState,
    val albumCollectionListState: LazyListState,
    val albumCollectionGridState: HomeScreenGridState,
    val folderListState: LazyListState,
    val folderGridState: HomeScreenGridState
)

@Composable
fun rememberGalleryScrollStateHolder(navState: GalleryNavigationState): GalleryScrollStateHolder {
    val homeListState = remember { LazyListState() }
    val homeGridState = remember { HomeScreenGridState() }
    val albumCollectionListState = key(
        navState.albumFilter,
        navState.albumFilterReturnDestination,
        navState.collectionOpenGeneration
    ) {
        rememberLazyListState()
    }
    val albumCollectionGridState = key(
        navState.albumFilter,
        navState.albumFilterReturnDestination,
        navState.collectionOpenGeneration
    ) {
        remember { HomeScreenGridState() }
    }
    val folderListState = key(navState.albumFilter, navState.folderOpenGeneration) {
        rememberLazyListState(initialFirstVisibleItemIndex = 0, initialFirstVisibleItemScrollOffset = 0)
    }
    val folderGridState = key(navState.albumFilter, navState.folderOpenGeneration) {
        remember { HomeScreenGridState() }
    }
    return remember(
        homeListState,
        homeGridState,
        albumCollectionListState,
        albumCollectionGridState,
        folderListState,
        folderGridState
    ) {
        GalleryScrollStateHolder(
            homeListState = homeListState,
            homeGridState = homeGridState,
            albumCollectionListState = albumCollectionListState,
            albumCollectionGridState = albumCollectionGridState,
            folderListState = folderListState,
            folderGridState = folderGridState
        )
    }
}
