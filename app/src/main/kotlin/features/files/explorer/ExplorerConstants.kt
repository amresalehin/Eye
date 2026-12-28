package com.amresalehin.emregallery.files.explorer

/**
 * Shared thresholds, cache TTLs, and limits used across the Files explorer modules.
 */
internal object FileExplorerConstants {
    const val PREFS_NAME = "eye_file_explorer_prefs"
    const val KEY_BOOKMARKS = "custom_bookmarks_paths"
    const val MAX_SEARCH_RESULTS = Int.MAX_VALUE
    const val MAX_SCANNER_AFFECTED_PATHS = 5_000
    const val LARGE_FILE_THRESHOLD_BYTES = 50L * 1024L * 1024L // 50 MB
    const val RECENT_WINDOW_MILLIS = 7L * 24L * 60L * 60L * 1000L // 7 days
    const val SEARCH_INDEX_TTL_MS = 90_000L
    const val SQLITE_INDEX_FRESHNESS_MS = 5L * 60L * 1000L // 5 minutes
    const val SEARCH_INDEX_MAX_ENTRIES = Int.MAX_VALUE
    const val MAX_TEXT_EDITOR_BYTES = 512L * 1024L // 512 KB safe inline editor cap
    const val LARGE_TEXT_CHUNK_BYTES = 128 * 1024 // 128 KB page size for large text files
    const val MTP_FORMAT_ASSOCIATION = 0x3001 // 12289 (directories in MediaStore.Files)
}
