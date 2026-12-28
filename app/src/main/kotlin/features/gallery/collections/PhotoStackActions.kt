package com.amresalehin.emre.gallery.collections

import com.amresalehin.emre.core.catalog.MediaItem

/**
 * Validated plan for keeping a single chosen photo from a [PhotoStack]
 * and moving all other photos in that stack to Bin.
 */
data class KeepBestShotPlan(
    val stackId: String,
    val keptItem: MediaItem,
    val itemsToBin: List<MediaItem>,
    val urisToBin: Set<String>
) {
    val binCount: Int get() = itemsToBin.size
}

/**
 * Pure, testable decision helpers for [PhotoStackSheet] and [ViewerPhotoStackStrip].
 * Enforces the safety invariant that the kept shot is never included in the bin set.
 */
object PhotoStackActionPlanner {

    /**
     * Resolves the active selected item inside [PhotoStackSheet] when the stack updates
     * (for example, after changing top pick or binning/restoring items).
     */
    fun resolveSelectedItem(stack: PhotoStack, selectedUri: String?): MediaItem {
        if (!selectedUri.isNullOrBlank()) {
            stack.items.firstOrNull { it.uri == selectedUri }?.let { return it }
        }
        return stack.topPick
    }

    /**
     * Resolves the current live [PhotoStack] from a refreshed [StackedMediaProjection].
     * Prefers matching by [stackId] so changing the top pick never closes the sheet,
     * falling back to [fallbackMemberUri] if the stack membership changed slightly.
     */
    fun resolveLiveStack(
        projection: StackedMediaProjection,
        stackId: String?,
        fallbackMemberUri: String? = null
    ): PhotoStack? {
        if (!stackId.isNullOrBlank()) {
            projection.stackByTopUri.values
                .firstOrNull { it.id == stackId && it.count > 1 }
                ?.let { return it }
        }
        if (!fallbackMemberUri.isNullOrBlank()) {
            projection.stackByMemberUri[fallbackMemberUri]
                ?.takeIf { it.count > 1 }
                ?.let { return it }
        }
        return null
    }

    /**
     * Builds a validated [KeepBestShotPlan] that keeps [selectedUri] (falling back to
     * [PhotoStack.topPick] if absent) and bins every other distinct photo in [stack].
     *
     * Returns `null` if there is nothing safe to bin (e.g., a 1-photo stack).
     */
    fun planKeepBestShot(stack: PhotoStack, selectedUri: String?): KeepBestShotPlan? {
        if (stack.items.size < 2) return null
        val keptItem = resolveSelectedItem(stack, selectedUri)
        val itemsToBin = stack.items
            .asSequence()
            .filter { it.uri != keptItem.uri }
            .distinctBy { it.uri }
            .toList()
        if (itemsToBin.isEmpty()) return null
        val urisToBin = itemsToBin.mapTo(LinkedHashSet(itemsToBin.size)) { it.uri }
        check(keptItem.uri !in urisToBin) {
            "Safety invariant violated: kept shot ${keptItem.uri} appeared in bin set"
        }
        return KeepBestShotPlan(
            stackId = stack.id,
            keptItem = keptItem,
            itemsToBin = itemsToBin,
            urisToBin = urisToBin
        )
    }
}
