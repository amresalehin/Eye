package com.amresalehin.emre.core.catalog

data class CustomAlbum(
    val id: String,
    val name: String,
    val parentPath: String = "",
    val mediaUris: Set<String> = emptySet(),
    val aiDescription: String = "",
    val autoSync: Boolean = false,
    val excludedUris: Set<String> = emptySet(),
    val matchStrictness: String = "balanced"
) {
    val fullPath: String
        get() = if (parentPath.isBlank()) name else "$parentPath / $name"

    val isSmartAlbum: Boolean
        get() = aiDescription.isNotBlank()
}
