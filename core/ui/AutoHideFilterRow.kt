package com.amresalehin.emregallery.core.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Keeps filter chrome visible at the top, hides it while scrolling down, and reveals it again
 * when the user scrolls upward. The list itself remains the scroll owner.
 */
@Composable
internal fun rememberAutoHideFilterRow(
    listState: LazyListState,
    enabled: Boolean,
    resetKey: Any? = Unit
): Boolean {
    var isVisible by remember(listState) { mutableStateOf(true) }

    LaunchedEffect(listState, enabled, resetKey) {
        // Every newly opened collection/result/person starts with its filters available.
        isVisible = true
        if (!enabled) return@LaunchedEffect

        var previousIndex = listState.firstVisibleItemIndex
        var previousOffset = listState.firstVisibleItemScrollOffset

        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.isScrollInProgress
            )
        }.distinctUntilChanged().collect { (currentIndex, currentOffset, isScrolling) ->
            val nextVisibility = when {
                currentIndex == 0 && currentOffset == 0 -> true
                !isScrolling -> null
                else -> resolveAutoHideFilterRowVisibility(
                    previousIndex = previousIndex,
                    previousOffset = previousOffset,
                    currentIndex = currentIndex,
                    currentOffset = currentOffset
                )
            }
            if (nextVisibility != null) {
                isVisible = nextVisibility
            }
            previousIndex = currentIndex
            previousOffset = currentOffset
        }
    }

    return isVisible
}

/**
 * Returns true when the row should be shown, false when it should be hidden, or null when
 * no scroll movement occurred.
 */
internal fun resolveAutoHideFilterRowVisibility(
    previousIndex: Int,
    previousOffset: Int,
    currentIndex: Int,
    currentOffset: Int
): Boolean? = when {
    currentIndex == 0 && currentOffset == 0 -> true
    currentIndex > previousIndex -> false
    currentIndex < previousIndex -> true
    currentOffset > previousOffset -> false
    currentOffset < previousOffset -> true
    else -> null
}
