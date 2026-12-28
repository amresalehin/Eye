package com.amresalehin.emregallery.core.catalog

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Deterministic-per-session random sort helper shared across Home, Albums, Folders,
 * Favourites, Archive, Bin, Locked Folder, People, and Search.
 *
 * Uses a stable hash of (item key, session seed) so scrolling, viewer open/close, and
 * recompositions never reshuffle unexpectedly until the user explicitly taps Reshuffle
 * or re-selects Random.
 */
object RandomSortOrder {
    const val SORT_KEY = "random"

    private val _seed = MutableStateFlow(System.currentTimeMillis())
    val seed: StateFlow<Long> = _seed.asStateFlow()

    fun currentSeed(): Long = _seed.value

    fun reshuffle(): Long {
        val next = System.nanoTime() xor (_seed.value * 6364136223846793005L + 1442695040888963407L)
        _seed.value = next
        return next
    }

    fun isRandom(sortOrder: String): Boolean =
        sortOrder.equals(SORT_KEY, ignoreCase = true) ||
            sortOrder.equals("shuffle", ignoreCase = true)

    fun hashKey(key: String, seed: Long = _seed.value): Long {
        var h = seed xor (key.hashCode().toLong() * -7046029254386353131L)
        h = (h xor (h ushr 30)) * -4658895280553007687L
        h = (h xor (h ushr 27)) * -7723592293110705685L
        return h xor (h ushr 31)
    }

    fun sortMedia(media: List<MediaItem>, seed: Long = _seed.value): List<MediaItem> {
        if (media.size <= 1) return media
        return media.sortedWith(
            compareBy<MediaItem> { hashKey(it.uri, seed) }
                .thenBy { it.id }
        )
    }

    fun <T> sortByKey(items: List<T>, seed: Long = _seed.value, keySelector: (T) -> String): List<T> {
        if (items.size <= 1) return items
        return items.sortedBy { hashKey(keySelector(it), seed) }
    }
}
