package com.amresalehin.emregallery.files.explorer

data class IndexSyncCheckpoint(
    val rootPath: String,
    val lastSyncedMillis: Long,
    val fileCount: Int,
    val totalBytes: Long,
    val mediaStoreVersion: String = "",
    val mediaStoreGeneration: Long = -1L,
    val syncSource: String = ""
)

data class DirectorySnapshot(
    val directoryPath: String,
    val dirLastModifiedMillis: Long,
    val syncedAtMillis: Long
)

data class ContentIndexStats(
    val indexedCount: Int,
    val totalSearchableCount: Int
)

data class IndexedContentEntry(
    val path: String,
    val lastModifiedMillis: Long,
    val sizeBytes: Long,
    val body: String
)
