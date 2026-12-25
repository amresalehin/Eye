package com.amresalehin.emregallery.core.catalog

data class CustomAlbum(
    val id: String,
    val name: String,
    val parentPath: String = "",
    val mediaUris: Set<String> = emptySet()
) {
    val fullPath: String
        get() = if (parentPath.isBlank()) name else "$parentPath / $name"
}
