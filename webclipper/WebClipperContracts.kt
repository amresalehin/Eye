package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetAddress

/**
 * Domain contracts composed by [WebClipperEngine] via Kotlin interface delegation.
 */
interface WebClipperNetworkContract {
    fun activeHttpClient(useBrowserCookies: Boolean): OkHttpClient
    fun checkPublicHttpUrl(rawUrl: String): WebClipperEngine.UrlSafetyCheck
    fun isSafePublicHttpUrlSyntax(rawUrl: String): Boolean
    fun isSafePublicHttpUrl(rawUrl: String): Boolean
    fun isPublicInetAddress(addr: InetAddress): Boolean
    fun executeSafeRequest(
        initialRequest: Request,
        maxRedirects: Int = 10,
        client: OkHttpClient = WebClipperNetworkGuard.httpClient
    ): okhttp3.Response?
    fun canonicalizeUrl(rawUrl: String?): String?
    fun extractDomain(rawUrl: String?): String
    fun isVideoUrl(rawUrl: String?): Boolean
    fun estimateReadingMinutes(text: String): Int
}

interface WebClipperDomExtractionContract {
    fun parseExtractedJson(rawJson: String?): ExtractedWebPage
    fun createUnavailablePreview(url: String, fallbackTitle: String? = null): ExtractedWebPage
    fun attachScreenshotFallback(
        extracted: ExtractedWebPage?,
        screenshotPath: String?,
        url: String,
        fallbackTitle: String?,
        force: Boolean = false
    ): ExtractedWebPage?
    fun resolveBookmarkThumbnailAfterCache(
        candidateThumbnail: String?,
        screenshotFallbackPath: String?,
        thumbnailCachedLocally: Boolean,
        downloadImagesOffline: Boolean
    ): String?
    fun extractFromHtml(html: String, baseUrl: String? = null): ExtractedWebPage
}

interface WebClipperSettingsContract {
    val settingsFlow: StateFlow<WebClipperSettings>
    val readerPrefsFlow: StateFlow<ReaderTypographyPrefs>
    fun getSettings(context: Context): WebClipperSettings
    fun updateSettings(
        context: Context,
        update: (WebClipperSettings) -> WebClipperSettings
    ): WebClipperSettings
    fun getReaderTypographyPrefs(context: Context): ReaderTypographyPrefs
    fun updateReaderTypographyPrefs(
        context: Context,
        update: (ReaderTypographyPrefs) -> ReaderTypographyPrefs
    ): ReaderTypographyPrefs
}

interface WebClipperRulesAndListsContract {
    fun addRule(
        context: Context,
        urlContains: String = "",
        tags: List<String> = emptyList(),
        autoPin: Boolean = false,
        trigger: WebClipRuleTrigger = WebClipRuleTrigger.ON_SAVE,
        titleContains: String = "",
        hasTag: String = "",
        clipTypeFilter: String? = null,
        addToListId: String? = null,
        autoArchive: Boolean = false,
        saveOfflineArchive: Boolean = false
    )
    fun updateRule(
        context: Context,
        ruleId: String,
        urlContains: String = "",
        tags: List<String> = emptyList(),
        autoPin: Boolean = false,
        trigger: WebClipRuleTrigger = WebClipRuleTrigger.ON_SAVE,
        titleContains: String = "",
        hasTag: String = "",
        clipTypeFilter: String? = null,
        addToListId: String? = null,
        autoArchive: Boolean = false,
        saveOfflineArchive: Boolean = false
    )
    fun deleteRule(context: Context, ruleId: String)
    fun addList(context: Context, name: String, parentId: String? = null): BookmarkList?
    fun updateList(
        context: Context,
        listId: String,
        newName: String,
        newParentId: String? = null
    ): BookmarkList?
    fun deleteList(context: Context, listId: String)
    fun collectListAndDescendantIds(lists: List<BookmarkList>, rootId: String): Set<String>
    fun formatListDisplayPath(lists: List<BookmarkList>, listId: String): String
    fun addSmartList(
        context: Context,
        name: String,
        query: String = "",
        tag: String? = null,
        clipType: String? = null,
        unreadOnly: Boolean = false,
        pinnedOnly: Boolean = false,
        maxReadingMinutes: Int? = null
    ): SmartBookmarkList?
    fun updateSmartList(
        context: Context,
        smartListId: String,
        name: String,
        query: String = "",
        tag: String? = null,
        clipType: String? = null,
        unreadOnly: Boolean = false,
        pinnedOnly: Boolean = false,
        maxReadingMinutes: Int? = null
    ): SmartBookmarkList?
    fun deleteSmartList(context: Context, smartListId: String)
    fun matchesSmartList(clip: WebClipRecord, smart: SmartBookmarkList): Boolean
}

interface WebClipperMetadataContract {
    fun setClipLists(context: Context, file: File, listIds: List<String>): WebClipRecord?
    fun togglePin(context: Context, file: File): WebClipRecord?
    fun toggleArchive(context: Context, file: File): WebClipRecord?
    fun toggleRead(context: Context, file: File): WebClipRecord?
    fun markRead(context: Context, file: File, isRead: Boolean): WebClipRecord?
    fun updateReadingProgress(context: Context, file: File, progress: Float): WebClipRecord?
    fun bulkMarkRead(context: Context, files: List<File>, isRead: Boolean)
    fun renameTag(context: Context, oldTag: String, newTag: String): Int
    fun deleteTag(context: Context, tagPath: String, includeChildren: Boolean = true): Int
    fun bulkAddTags(context: Context, files: List<File>, tagsToAdd: List<String>)
    fun updateTags(context: Context, file: File, tags: List<String>): WebClipRecord?
    fun addHighlight(
        context: Context,
        file: File,
        highlightText: String,
        note: String? = null,
        color: String = "yellow"
    ): WebClipRecord?
    fun updatePersonalNote(context: Context, file: File, note: String): WebClipRecord?
    fun listAllHighlights(context: Context): List<ClipHighlight>
}

interface WebClipperStorageContract {
    val clipsVersion: StateFlow<Long>
    fun findClipByCanonicalUrlCached(context: Context, canonicalUrl: String): File?
    fun readClipBody(file: File): String
    fun resolveArchiveOutputFile(context: Context, clipFile: File): File
    fun attachArchivePath(context: Context, clipFile: File, archivePath: String)
    fun listClips(context: Context): List<WebClipRecord>
    fun parseClipFile(file: File): WebClipRecord?
}

interface WebClipperTrashContract {
    fun moveToTrash(context: Context, record: WebClipRecord): File?
    fun restoreFromTrash(context: Context, trashedFile: File): WebClipRecord?
    fun listTrashedClips(context: Context): List<WebClipRecord>
    fun purgeExpiredTrash(context: Context): Int
    fun emptyTrash(context: Context): Int
    fun deleteClip(context: Context, record: WebClipRecord)
}

interface WebClipperUrlClippingContract {
    suspend fun enqueueDurableUrlClip(
        context: Context,
        url: String,
        fallbackTitle: String? = null,
        baseTags: List<String> = emptyList(),
        initialHighlight: String? = null
    ): WebClipResult
    suspend fun clipUrl(
        context: Context,
        url: String,
        fallbackTitle: String? = null,
        baseTags: List<String> = emptyList(),
        archivePath: String? = null,
        createdIsoOverride: String? = null,
        existingFileOverride: File? = null,
        forceRefresh: Boolean = false,
        clipTypeOverride: String? = null
    ): WebClipResult
    suspend fun captureManualScreenshot(
        context: Context,
        clip: WebClipRecord
    ): WebClipResult
    fun markClipFailed(context: Context, file: File, reason: String)
    fun retryFailedClips(context: Context): Int
}

interface WebClipperClipSavingContract {
    suspend fun saveExtractedClip(
        context: Context,
        url: String,
        extracted: ExtractedWebPage,
        baseTags: List<String> = emptyList(),
        archivePath: String? = null,
        createdIsoOverride: String? = null,
        existingFileOverride: File? = null,
        forceRefresh: Boolean = false,
        clipTypeOverride: String? = null,
        clipStatusOverride: String? = null,
        screenshotFallbackPath: String? = null,
        screenshotAlreadyAttempted: Boolean = false
    ): WebClipResult
}

interface WebClipperMediaBookmarkContract {
    suspend fun saveQuickNoteBookmark(
        context: Context,
        title: String?,
        body: String,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult
    suspend fun saveImageBookmark(
        context: Context,
        imageUri: Uri,
        title: String? = null,
        note: String? = null,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult
    suspend fun savePdfBookmark(
        context: Context,
        pdfUri: Uri,
        title: String? = null,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult
}

interface WebClipperImportExportContract {
    fun parseNetscapeBookmarksHtml(html: String): List<ParsedNetscapeBookmark>
    suspend fun importNetscapeBookmarksHtml(
        context: Context,
        html: String,
        reuseFoldersAsTags: Boolean = true,
        enrichInBackground: Boolean = true
    ): BookmarkImportResult
    suspend fun exportNetscapeBookmarksHtml(context: Context): File
    suspend fun exportHighlightsMarkdown(context: Context): File
    suspend fun previewTidyUpTags(context: Context): TagTidyPlan
    suspend fun applyTidyUpTags(context: Context, plan: TagTidyPlan): TagTidyResult
    suspend fun undoTidyUpTags(
        context: Context,
        previousTagsByPath: Map<String, List<String>>
    ): Int
}

interface WebClipperExternalEnrichmentContract {
    suspend fun lookupWaybackSnapshot(url: String): WaybackLookupResult
    fun extractGitHubRepoSlug(url: String?): Pair<String, String>?
    suspend fun enrichGitHubRepoClip(
        context: Context,
        record: WebClipRecord
    ): GitHubRepoMetadata?
}

interface WebClipperSearchContract {
    suspend fun searchClips(
        context: Context,
        scopedClips: List<WebClipRecord>,
        query: String,
        mode: BookmarkSearchMode = BookmarkSearchMode.HYBRID
    ): List<Pair<WebClipRecord, String?>>
    fun searchClipsFullText(
        scopedClips: List<WebClipRecord>,
        query: String
    ): List<Pair<WebClipRecord, String?>>
}

interface WebClipperAiPromptContract {
    fun previewAiEnrichmentRequest(
        settings: WebClipperSettings,
        systemPromptOverride: String = settings.aiEnrichmentSystemPrompt,
        userPromptOverride: String = settings.aiEnrichmentPrompt,
        sampleExistingTags: List<String> = listOf("research", "android", "reading-list"),
        finalPromptOverride: String = settings.aiEnrichmentFinalPromptOverride
    ): Pair<String, String>
    fun resolveBookmarkFinalPrompt(
        override: String,
        title: String,
        excerpt: String,
        existingTags: List<String> = emptyList()
    ): String
    fun collectExistingTagVocabulary(context: Context, limit: Int = 500): List<String>
    fun buildAiEnrichmentPrompt(
        title: String,
        excerpt: String,
        template: String = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT,
        existingTags: List<String> = emptyList()
    ): String
    fun prepareAiExcerpt(markdown: String, maxChars: Int = 0): String
    fun parseAiEnrichmentJson(
        rawOutput: String,
        maxTags: Int = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS
    ): WebClipperEngine.AiClipEnrichment?
}

interface WebClipperAiEnrichmentContract {
    fun isClipAiEnriched(clip: WebClipRecord): Boolean
    fun isClipEligibleForAiEnrichment(clip: WebClipRecord): Boolean
    suspend fun isAiEnrichmentReady(context: Context): Boolean
    suspend fun clearAiEnrichment(context: Context): Int
    suspend fun enrichClipWithAiDetailed(
        context: Context,
        clip: WebClipRecord
    ): WebClipperEngine.AiEnrichmentOutcome
}
