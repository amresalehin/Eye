package com.amresalehin.emregallery.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * User-configurable toggles controlling which search sources, matching strategies,
 * and result-ranking behaviors are active in Gallery Search.
 *
 * Explicit structured operators (e.g. `text:`, `person:`, `color:`, `place:`, `note:`)
 * still work even if a source is toggled off for general free-text search.
 */
data class SearchSettings(
    // Search sources
    val includeFilenameAndFolder: Boolean = true,
    val includeOcrText: Boolean = true,
    val includeAiMetadata: Boolean = true,
    val includeVisualSemantic: Boolean = true,
    val includeKnowledgeSemantic: Boolean = true,
    val includePeopleAndFaces: Boolean = true,
    val includeVideoFaces: Boolean = true,
    val includePlaces: Boolean = true,
    val includeNotes: Boolean = true,
    val includeColors: Boolean = true,
    val includeAlbumsAndTags: Boolean = true,

    // Matching & intelligence
    val fuzzyMatchingEnabled: Boolean = true,
    val naturalLanguageParsingEnabled: Boolean = true,
    val aiGroundedQaEnabled: Boolean = false,
    val showMatchBadges: Boolean = true,
    val includeArchivedMedia: Boolean = false,

    // Ranking & history
    val preferRelevanceSort: Boolean = true,
    val flattenGroupingOnRelevance: Boolean = true,
    val saveRecentSearches: Boolean = true
) {
    val activeSourceCount: Int
        get() = listOf(
            includeFilenameAndFolder,
            includeOcrText,
            includeAiMetadata,
            includeVisualSemantic,
            includeKnowledgeSemantic,
            includePeopleAndFaces,
            includePlaces,
            includeNotes,
            includeColors,
            includeAlbumsAndTags
        ).count { it }
}

/**
 * Persistent SharedPreferences-backed store for [SearchSettings] with reactive [StateFlow] updates
 * shared between the Search Settings screen and the Search View Options bottom sheet.
 */
object SearchSettingsStore {
    private const val PREFS_NAME = "emre_search_settings"

    private const val KEY_FILENAME_FOLDER = "include_filename_folder"
    private const val KEY_OCR = "include_ocr"
    private const val KEY_AI_METADATA = "include_ai_metadata"
    private const val KEY_VISUAL_SEMANTIC = "include_visual_semantic"
    private const val KEY_KNOWLEDGE_SEMANTIC = "include_knowledge_semantic"
    private const val KEY_PEOPLE_FACES = "include_people_faces"
    private const val KEY_VIDEO_FACES = "include_video_faces"
    private const val KEY_PLACES = "include_places"
    private const val KEY_NOTES = "include_notes"
    private const val KEY_COLORS = "include_colors"
    private const val KEY_ALBUMS_TAGS = "include_albums_tags"

    private const val KEY_FUZZY = "fuzzy_matching_enabled"
    private const val KEY_NL_PARSING = "nl_parsing_enabled"
    private const val KEY_AI_QA = "ai_grounded_qa_enabled"
    private const val KEY_MATCH_BADGES = "show_match_badges"
    private const val KEY_INCLUDE_ARCHIVED = "include_archived_media"

    private const val KEY_PREFER_RELEVANCE = "prefer_relevance_sort"
    private const val KEY_FLATTEN_RELEVANCE = "flatten_grouping_on_relevance"
    private const val KEY_SAVE_RECENT = "save_recent_searches"

    private val stateLock = Any()

    @Volatile
    private var initialized = false

    private val _settings = MutableStateFlow(SearchSettings())

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun settingsFlow(context: Context): StateFlow<SearchSettings> {
        ensureLoaded(context)
        return _settings.asStateFlow()
    }

    fun get(context: Context): SearchSettings {
        ensureLoaded(context)
        return _settings.value
    }

    fun update(context: Context, transform: (SearchSettings) -> SearchSettings): SearchSettings {
        synchronized(stateLock) {
            val current = readFromPrefs(context)
            val updated = transform(current)
            writeToPrefs(context, updated)
            initialized = true
            _settings.value = updated
            return updated
        }
    }

    fun reset(context: Context): SearchSettings = update(context) { SearchSettings() }

    private fun ensureLoaded(context: Context) {
        if (initialized) return
        synchronized(stateLock) {
            if (!initialized) {
                _settings.value = readFromPrefs(context)
                initialized = true
            }
        }
    }

    private fun readFromPrefs(context: Context): SearchSettings {
        val p = prefs(context)
        return SearchSettings(
            includeFilenameAndFolder = p.getBoolean(KEY_FILENAME_FOLDER, true),
            includeOcrText = p.getBoolean(KEY_OCR, true),
            includeAiMetadata = p.getBoolean(KEY_AI_METADATA, true),
            includeVisualSemantic = p.getBoolean(KEY_VISUAL_SEMANTIC, true),
            includeKnowledgeSemantic = p.getBoolean(KEY_KNOWLEDGE_SEMANTIC, true),
            includePeopleAndFaces = p.getBoolean(KEY_PEOPLE_FACES, true),
            includeVideoFaces = p.getBoolean(KEY_VIDEO_FACES, true),
            includePlaces = p.getBoolean(KEY_PLACES, true),
            includeNotes = p.getBoolean(KEY_NOTES, true),
            includeColors = p.getBoolean(KEY_COLORS, true),
            includeAlbumsAndTags = p.getBoolean(KEY_ALBUMS_TAGS, true),
            fuzzyMatchingEnabled = p.getBoolean(KEY_FUZZY, true),
            naturalLanguageParsingEnabled = p.getBoolean(KEY_NL_PARSING, true),
            aiGroundedQaEnabled = p.getBoolean(KEY_AI_QA, false),
            showMatchBadges = p.getBoolean(KEY_MATCH_BADGES, true),
            includeArchivedMedia = p.getBoolean(KEY_INCLUDE_ARCHIVED, false),
            preferRelevanceSort = p.getBoolean(KEY_PREFER_RELEVANCE, true),
            flattenGroupingOnRelevance = p.getBoolean(KEY_FLATTEN_RELEVANCE, true),
            saveRecentSearches = p.getBoolean(KEY_SAVE_RECENT, true)
        )
    }

    private fun writeToPrefs(context: Context, s: SearchSettings) {
        prefs(context).edit()
            .putBoolean(KEY_FILENAME_FOLDER, s.includeFilenameAndFolder)
            .putBoolean(KEY_OCR, s.includeOcrText)
            .putBoolean(KEY_AI_METADATA, s.includeAiMetadata)
            .putBoolean(KEY_VISUAL_SEMANTIC, s.includeVisualSemantic)
            .putBoolean(KEY_KNOWLEDGE_SEMANTIC, s.includeKnowledgeSemantic)
            .putBoolean(KEY_PEOPLE_FACES, s.includePeopleAndFaces)
            .putBoolean(KEY_VIDEO_FACES, s.includeVideoFaces)
            .putBoolean(KEY_PLACES, s.includePlaces)
            .putBoolean(KEY_NOTES, s.includeNotes)
            .putBoolean(KEY_COLORS, s.includeColors)
            .putBoolean(KEY_ALBUMS_TAGS, s.includeAlbumsAndTags)
            .putBoolean(KEY_FUZZY, s.fuzzyMatchingEnabled)
            .putBoolean(KEY_NL_PARSING, s.naturalLanguageParsingEnabled)
            .putBoolean(KEY_AI_QA, s.aiGroundedQaEnabled)
            .putBoolean(KEY_MATCH_BADGES, s.showMatchBadges)
            .putBoolean(KEY_INCLUDE_ARCHIVED, s.includeArchivedMedia)
            .putBoolean(KEY_PREFER_RELEVANCE, s.preferRelevanceSort)
            .putBoolean(KEY_FLATTEN_RELEVANCE, s.flattenGroupingOnRelevance)
            .putBoolean(KEY_SAVE_RECENT, s.saveRecentSearches)
            .apply()
    }
}
