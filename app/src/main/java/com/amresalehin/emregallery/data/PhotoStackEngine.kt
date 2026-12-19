package com.amresalehin.emregallery.data

import kotlin.math.abs

data class PhotoStack(
    val id: String,
    val topPick: MediaItem,
    val items: List<MediaItem>
) {
    val count: Int get() = items.size
}

data class StackedMediaProjection(
    val displayMedia: List<MediaItem>,
    val stackByTopUri: Map<String, PhotoStack>,
    val stackByMemberUri: Map<String, PhotoStack>
)

/**
 * Groups near-in-time burst / similar shots from the same folder into Google Photos-style
 * collapsible stacks in O(N) time.
 */
object PhotoStackEngine {
    const val DEFAULT_MAX_GAP_MILLIS = 12_000L

    fun project(
        sortedMedia: List<MediaItem>,
        unstackedIds: Set<String> = emptySet(),
        customTopPicks: Map<String, String> = emptyMap(),
        favourites: Set<String> = emptySet(),
        maxGapMillis: Long = DEFAULT_MAX_GAP_MILLIS
    ): StackedMediaProjection {
        if (sortedMedia.size < 2) {
            return StackedMediaProjection(sortedMedia, emptyMap(), emptyMap())
        }

        val displayMedia = ArrayList<MediaItem>(sortedMedia.size)
        val stackByTopUri = HashMap<String, PhotoStack>()
        val stackByMemberUri = HashMap<String, PhotoStack>()

        var i = 0
        while (i < sortedMedia.size) {
            val anchor = sortedMedia[i]
            if (anchor.isVideo) {
                displayMedia.add(anchor)
                i++
                continue
            }

            val group = ArrayList<MediaItem>(4)
            group.add(anchor)
            var prev = anchor
            var j = i + 1
            while (j < sortedMedia.size) {
                val candidate = sortedMedia[j]
                if (canStackTogether(prev, candidate, maxGapMillis)) {
                    group.add(candidate)
                    prev = candidate
                    j++
                } else {
                    break
                }
            }

            if (group.size >= 2) {
                val stackId = computeStackId(group)
                if (stackId in unstackedIds) {
                    displayMedia.addAll(group)
                } else {
                    val topPick = selectTopPick(group, customTopPicks[stackId], favourites)
                    val stack = PhotoStack(id = stackId, topPick = topPick, items = group)
                    displayMedia.add(topPick)
                    stackByTopUri[topPick.uri] = stack
                    for (member in group) {
                        stackByMemberUri[member.uri] = stack
                    }
                }
            } else {
                displayMedia.add(anchor)
            }
            i = j
        }

        return StackedMediaProjection(
            displayMedia = displayMedia,
            stackByTopUri = stackByTopUri,
            stackByMemberUri = stackByMemberUri
        )
    }

    private fun canStackTogether(a: MediaItem, b: MediaItem, maxGapMillis: Long): Boolean {
        if (a.isVideo || b.isVideo) return false
        if (!a.relativePath.equals(b.relativePath, ignoreCase = true)) return false
        val ta = effectiveTimeMillis(a)
        val tb = effectiveTimeMillis(b)
        if (ta <= 0L || tb <= 0L) return false
        if (abs(ta - tb) > maxGapMillis) return false

        // Keep portrait & landscape shots separate so stacks feel visually cohesive
        if (a.width > 0 && a.height > 0 && b.width > 0 && b.height > 0) {
            val arA = a.width.toFloat() / a.height.toFloat()
            val arB = b.width.toFloat() / b.height.toFloat()
            if (abs(arA - arB) > 0.30f) return false
        }
        return true
    }

    private fun effectiveTimeMillis(item: MediaItem): Long =
        if (item.dateTakenMillis > 0L) item.dateTakenMillis else item.dateAddedSeconds * 1000L

    private fun computeStackId(items: List<MediaItem>): String {
        val sortedUris = items.map { it.uri }.sorted()
        return "stack_${sortedUris.first().hashCode()}_${sortedUris.last().hashCode()}_${items.size}"
    }

    private fun selectTopPick(
        items: List<MediaItem>,
        customTopPickUri: String?,
        favourites: Set<String>
    ): MediaItem {
        if (!customTopPickUri.isNullOrBlank()) {
            items.firstOrNull { it.uri == customTopPickUri }?.let { return it }
        }
        return items.maxWithOrNull(
            compareBy<MediaItem> { it.uri in favourites }
                .thenBy { it.width.toLong() * it.height.toLong() }
                .thenBy { it.sizeBytes }
                .thenBy { effectiveTimeMillis(it) }
        ) ?: items.first()
    }
}
