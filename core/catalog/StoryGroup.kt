package com.amresalehin.emregallery.core.catalog

/**
 * Represents a cohesive collection of memories (e.g. "On this day · 2024", "Trip to Paris").
 */
enum class StoryKind {
    EVENT,
    ACTIONABLE_DIGEST,
    IMPORTANT_DIGEST,
    INTERESTING_DIGEST
}

data class StoryGroup(
    val title: String,
    val items: List<MediaItem>,
    val kind: StoryKind = StoryKind.EVENT,
    val subtitle: String = ""
)
