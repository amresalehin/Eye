package com.amresalehin.emregallery.studio.backup

import com.amresalehin.emregallery.core.catalog.CustomAlbum
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class BackupCategory(
    val id: String,
    val title: String,
    val subtitle: String,
    val dbFileNames: List<String>,
    val defaultSelected: Boolean = true,
    val requiresEncryption: Boolean = false
) {
    COLLECTIONS(
        id = "collections",
        title = "Albums & Curation",
        subtitle = "Custom albums, favourites, archive, notes, manual tags & people",
        dbFileNames = listOf("emre_media_notes.db")
    ),
    FACES(
        id = "faces",
        title = "People & Faces",
        subtitle = "Named people, face clusters, embeddings & feedback",
        dbFileNames = listOf("face_index.db")
    ),
    OCR(
        id = "ocr",
        title = "OCR & Text Search",
        subtitle = "Extracted text, bounding boxes & full-text search index",
        dbFileNames = listOf("ocr_results.db", "ocr_search.db")
    ),
    AI_METADATA(
        id = "ai_metadata",
        title = "AI Descriptions & Tags",
        subtitle = "Generated titles, descriptions, tags, colors & suggested albums",
        dbFileNames = listOf("emre_ai_metadata.db", "emre_media_colors.db")
    ),
    SEMANTIC(
        id = "semantic",
        title = "Semantic Search Index",
        subtitle = "Visual embeddings, search chunks, knowledge graph & vault workspaces",
        dbFileNames = listOf(
            "emre_semantic_embeddings.db",
            "emre_media_knowledge.db",
            "emre_knowledge_links.db",
            "emre_knowledge_graph.db",
            "emre_vault_workspaces.db"
        )
    ),
    EXIF_AND_MAP(
        id = "exif_and_map",
        title = "EXIF & Map Cache",
        subtitle = "Cached camera metadata & photo map coordinates",
        dbFileNames = listOf("exif_metadata_cache.db", "photo_map_locations.db", "emre_metadata.db", "emre_metadata_undo.db")
    ),
    SETTINGS_AND_WORKFLOWS(
        id = "settings_and_workflows",
        title = "Settings & Workflows",
        subtitle = "App preferences, stack curation, metadata presets, batch workflows & date fixer",
        dbFileNames = emptyList()
    ),
    TRANSCRIPTS_AND_TIMELINE(
        id = "transcripts_and_timeline",
        title = "Transcripts, Timeline & Files",
        subtitle = "Speech transcripts & audio, Google Timeline session & file explorer bookmarks",
        dbFileNames = listOf("eye_file_explorer.db")
    ),
    LOCKED_VAULT(
        id = "locked_vault",
        title = "Locked Folder Vault",
        subtitle = "Encrypted private vault files (requires backup passphrase)",
        dbFileNames = emptyList(),
        defaultSelected = false,
        requiresEncryption = true
    );

    companion object {
        val defaultExportSelection: Set<BackupCategory>
            get() = entries.filter { it.defaultSelected }.toSet()

        fun fromId(id: String): BackupCategory? = entries.firstOrNull { it.id == id }
    }
}

enum class RestoreMode {
    REPLACE,
    MERGE
}

data class BackupOptions(
    val categories: Set<BackupCategory> = BackupCategory.defaultExportSelection,
    val passphrase: String? = null
)

data class MediaFingerprint(
    val uri: String,
    val name: String,
    val relativePath: String,
    val sizeBytes: Long,
    val dateTakenMillis: Long,
    val dateModifiedSeconds: Long = 0L,
    val mimeType: String? = null
)

data class BackupCollectionsSnapshot(
    val favourites: Set<String> = emptySet(),
    val archive: Set<String> = emptySet(),
    val customAlbums: List<CustomAlbum> = emptyList(),
    val customTagsMap: Map<String, Set<String>> = emptyMap(),
    val customPeopleMap: Map<String, Set<String>> = emptyMap(),
    val recentSearches: List<String> = emptyList()
) {
    fun allReferencedUris(): Set<String> = buildSet {
        addAll(favourites)
        addAll(archive)
        customAlbums.forEach { addAll(it.mediaUris) }
        addAll(customTagsMap.keys)
        addAll(customPeopleMap.keys)
    }
}

data class BackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val createdAtMillis: Long,
    val appVersionName: String,
    val deviceModel: String,
    val encrypted: Boolean,
    val categories: List<String>,
    val databaseFiles: List<String>,
    val mediaFingerprintCount: Int,
    val summaryCounts: Map<String, Int> = emptyMap()
) {
    companion object {
        const val CURRENT_FORMAT_VERSION = 2
    }
}

data class BackupPreview(
    val manifest: BackupManifest,
    val isEncrypted: Boolean,
    val archiveSizeBytes: Long
)

data class LocalIntelligenceSummary(
    val totalDatabaseBytes: Long,
    val databaseSizeByCategory: Map<BackupCategory, Long>,
    val customAlbumCount: Int,
    val favouriteCount: Int,
    val archivedCount: Int,
    val namedPeopleCount: Int,
    val faceCount: Int,
    val ocrDocumentCount: Int,
    val aiAnalysisCount: Int,
    val semanticEmbeddingCount: Int,
    val mappedLocationCount: Int,
    val workflowFileCount: Int = 0,
    val transcriptCount: Int = 0,
    val timelineFileCount: Int = 0,
    val lockedVaultFileCount: Int = 0
)

data class BackupProgress(
    val stage: String,
    val fraction: Float
)

data class UriRemapResult(
    val uriMap: Map<String, String>,
    val exactCount: Int,
    val remappedCount: Int,
    val unmatchedCount: Int
) {
    val totalProcessed: Int get() = exactCount + remappedCount + unmatchedCount
}

data class BackupExportResult(
    val bytesWritten: Long,
    val includedCategories: Set<BackupCategory>,
    val databaseCount: Int,
    val fingerprintedMediaCount: Int,
    val encrypted: Boolean
)

data class BackupRestoreResult(
    val restoredCategories: Set<BackupCategory>,
    val restoredDatabaseCount: Int,
    val collectionsRestored: Boolean,
    val exactMatches: Int,
    val remappedMatches: Int,
    val unmatchedCount: Int
)

class BackupPassphraseRequiredException : Exception("This backup is encrypted and requires a passphrase.")
class InvalidBackupPassphraseException(cause: Throwable? = null) :
    Exception("Incorrect passphrase or corrupted backup file.", cause)
class InvalidBackupArchiveException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/**
 * Process-wide reactive event bus emitted whenever a backup restore replaces local
 * intelligence databases or collections. ViewModels, SearchEngine, and Compose screens
 * observe [restoreVersion] / [restoreCompleted] to drop stale SQLiteOpenHelper instances,
 * clear in-memory caches, and reload restored data immediately without restarting the app.
 */
object BackupRestoreEvents {
    private val _restoreVersion = MutableStateFlow(0L)
    val restoreVersion: StateFlow<Long> = _restoreVersion.asStateFlow()

    private val _restoreCompleted = MutableSharedFlow<Set<BackupCategory>>(extraBufferCapacity = 16)
    val restoreCompleted: SharedFlow<Set<BackupCategory>> = _restoreCompleted.asSharedFlow()

    fun notifyRestoreCompleted(categories: Set<BackupCategory>) {
        _restoreVersion.update { it + 1L }
        _restoreCompleted.tryEmit(categories)
    }
}
