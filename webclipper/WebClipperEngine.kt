package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetAddress

/**
 * Thin public facade for Emre's Web Clipper & Read-It-Later engine.
 * Preserves 100% API compatibility while delegating to focused internal modules in this package.
 */
object WebClipperEngine {

    const val DOM_MARKDOWN_EXTRACTOR_JS: String = WebClipperDomScript.DOM_MARKDOWN_EXTRACTOR_JS

    val settingsFlow: StateFlow<WebClipperSettings>
        get() = WebClipperSettingsStore.settingsFlow

    val readerPrefsFlow: StateFlow<ReaderTypographyPrefs>
        get() = WebClipperSettingsStore.readerPrefsFlow

    val clipsVersion: StateFlow<Long>
        get() = WebClipperStorageDao.clipsVersion

    internal enum class UrlSafetyCheck {
        SAFE,
        BLOCKED_UNSAFE,
        DNS_ERROR
    }

    internal data class AiClipEnrichment(
        val summary: String?,
        val tags: List<String>
    )

    sealed class AiEnrichmentOutcome {
        data object Success : AiEnrichmentOutcome()
        data class Failure(val reason: String) : AiEnrichmentOutcome()
    }

    internal fun activeHttpClient(useBrowserCookies: Boolean): OkHttpClient =
        WebClipperNetworkGuard.activeHttpClient(useBrowserCookies)

    internal fun checkPublicHttpUrl(rawUrl: String): UrlSafetyCheck =
        WebClipperNetworkGuard.checkPublicHttpUrl(rawUrl)

    internal fun isSafePublicHttpUrlSyntax(rawUrl: String): Boolean =
        WebClipperNetworkGuard.isSafePublicHttpUrlSyntax(rawUrl)

    internal fun isSafePublicHttpUrl(rawUrl: String): Boolean =
        WebClipperNetworkGuard.isSafePublicHttpUrl(rawUrl)

    internal fun isPublicInetAddress(addr: InetAddress): Boolean =
        WebClipperNetworkGuard.isPublicInetAddress(addr)

    internal fun executeSafeRequest(
        initialRequest: Request,
        maxRedirects: Int = 10,
        client: OkHttpClient = WebClipperNetworkGuard.httpClient
    ): okhttp3.Response? =
        WebClipperNetworkGuard.executeSafeRequest(initialRequest, maxRedirects, client)

    fun canonicalizeUrl(rawUrl: String?): String? =
        WebClipperNetworkGuard.canonicalizeUrl(rawUrl)

    fun extractDomain(rawUrl: String?): String =
        WebClipperNetworkGuard.extractDomain(rawUrl)

    fun isVideoUrl(rawUrl: String?): Boolean =
        WebClipperNetworkGuard.isVideoUrl(rawUrl)

    fun estimateReadingMinutes(text: String): Int =
        WebClipperNetworkGuard.estimateReadingMinutes(text)

    fun parseExtractedJson(rawJson: String?): ExtractedWebPage =
        WebClipperDomExtractor.parseExtractedJson(rawJson)

    internal fun createUnavailablePreview(url: String, fallbackTitle: String? = null): ExtractedWebPage =
        WebClipperDomExtractor.createUnavailablePreview(url, fallbackTitle)

    internal fun attachScreenshotFallback(
        extracted: ExtractedWebPage?,
        screenshotPath: String?,
        url: String,
        fallbackTitle: String?,
        force: Boolean = false
    ): ExtractedWebPage? =
        WebClipperDomExtractor.attachScreenshotFallback(extracted, screenshotPath, url, fallbackTitle, force)

    internal fun resolveBookmarkThumbnailAfterCache(
        candidateThumbnail: String?,
        screenshotFallbackPath: String?,
        thumbnailCachedLocally: Boolean,
        downloadImagesOffline: Boolean
    ): String? =
        WebClipperDomExtractor.resolveBookmarkThumbnailAfterCache(candidateThumbnail, screenshotFallbackPath, thumbnailCachedLocally, downloadImagesOffline)

    internal fun extractFromHtml(html: String, baseUrl: String? = null): ExtractedWebPage =
        WebClipperDomExtractor.extractFromHtml(html, baseUrl)

    fun getSettings(context: Context): WebClipperSettings =
        WebClipperSettingsStore.getSettings(context)

    fun updateSettings(context: Context, update: (WebClipperSettings) -> WebClipperSettings): WebClipperSettings =
        WebClipperSettingsStore.updateSettings(context, update)

    fun getReaderTypographyPrefs(context: Context): ReaderTypographyPrefs =
        WebClipperSettingsStore.getReaderTypographyPrefs(context)

    fun updateReaderTypographyPrefs(
        context: Context,
        update: (ReaderTypographyPrefs) -> ReaderTypographyPrefs
    ): ReaderTypographyPrefs =
        WebClipperSettingsStore.updateReaderTypographyPrefs(context, update)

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
    ) =
        WebClipperRulesAndListsStore.addRule(context, urlContains, tags, autoPin, trigger, titleContains, hasTag, clipTypeFilter, addToListId, autoArchive, saveOfflineArchive)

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
    ) =
        WebClipperRulesAndListsStore.updateRule(context, ruleId, urlContains, tags, autoPin, trigger, titleContains, hasTag, clipTypeFilter, addToListId, autoArchive, saveOfflineArchive)

    fun deleteRule(context: Context, ruleId: String) =
        WebClipperRulesAndListsStore.deleteRule(context, ruleId)

    fun addList(context: Context, name: String, parentId: String? = null): BookmarkList? =
        WebClipperRulesAndListsStore.addList(context, name, parentId)

    fun updateList(context: Context, listId: String, newName: String, newParentId: String? = null): BookmarkList? =
        WebClipperRulesAndListsStore.updateList(context, listId, newName, newParentId)

    fun deleteList(context: Context, listId: String) =
        WebClipperRulesAndListsStore.deleteList(context, listId)

    fun collectListAndDescendantIds(lists: List<BookmarkList>, rootId: String): Set<String> =
        WebClipperRulesAndListsStore.collectListAndDescendantIds(lists, rootId)

    fun formatListDisplayPath(lists: List<BookmarkList>, listId: String): String =
        WebClipperRulesAndListsStore.formatListDisplayPath(lists, listId)

    fun addSmartList(
        context: Context,
        name: String,
        query: String = "",
        tag: String? = null,
        clipType: String? = null,
        unreadOnly: Boolean = false,
        pinnedOnly: Boolean = false,
        maxReadingMinutes: Int? = null
    ): SmartBookmarkList? =
        WebClipperRulesAndListsStore.addSmartList(context, name, query, tag, clipType, unreadOnly, pinnedOnly, maxReadingMinutes)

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
    ): SmartBookmarkList? =
        WebClipperRulesAndListsStore.updateSmartList(context, smartListId, name, query, tag, clipType, unreadOnly, pinnedOnly, maxReadingMinutes)

    fun deleteSmartList(context: Context, smartListId: String) =
        WebClipperRulesAndListsStore.deleteSmartList(context, smartListId)

    fun matchesSmartList(clip: WebClipRecord, smart: SmartBookmarkList): Boolean =
        WebClipperRulesAndListsStore.matchesSmartList(clip, smart)

    fun setClipLists(context: Context, file: File, listIds: List<String>): WebClipRecord? =
        WebClipperMetadataMutator.setClipLists(context, file, listIds)

    fun findClipByCanonicalUrlCached(context: Context, canonicalUrl: String): File? =
        WebClipperStorageDao.findClipByCanonicalUrlCached(context, canonicalUrl)

    fun togglePin(context: Context, file: File): WebClipRecord? =
        WebClipperMetadataMutator.togglePin(context, file)

    fun toggleArchive(context: Context, file: File): WebClipRecord? =
        WebClipperMetadataMutator.toggleArchive(context, file)

    fun toggleRead(context: Context, file: File): WebClipRecord? =
        WebClipperMetadataMutator.toggleRead(context, file)

    fun markRead(context: Context, file: File, isRead: Boolean): WebClipRecord? =
        WebClipperMetadataMutator.markRead(context, file, isRead)

    fun updateReadingProgress(context: Context, file: File, progress: Float): WebClipRecord? =
        WebClipperMetadataMutator.updateReadingProgress(context, file, progress)

    fun bulkMarkRead(context: Context, files: List<File>, isRead: Boolean) =
        WebClipperMetadataMutator.bulkMarkRead(context, files, isRead)

    fun renameTag(context: Context, oldTag: String, newTag: String): Int =
        WebClipperMetadataMutator.renameTag(context, oldTag, newTag)

    fun deleteTag(context: Context, tagPath: String, includeChildren: Boolean = true): Int =
        WebClipperMetadataMutator.deleteTag(context, tagPath, includeChildren)

    fun bulkAddTags(context: Context, files: List<File>, tagsToAdd: List<String>) =
        WebClipperMetadataMutator.bulkAddTags(context, files, tagsToAdd)

    fun updateTags(context: Context, file: File, tags: List<String>): WebClipRecord? =
        WebClipperMetadataMutator.updateTags(context, file, tags)

    fun addHighlight(
        context: Context,
        file: File,
        highlightText: String,
        note: String? = null,
        color: String = "yellow"
    ): WebClipRecord? =
        WebClipperMetadataMutator.addHighlight(context, file, highlightText, note, color)

    fun updatePersonalNote(context: Context, file: File, note: String): WebClipRecord? =
        WebClipperMetadataMutator.updatePersonalNote(context, file, note)

    fun listAllHighlights(context: Context): List<ClipHighlight> =
        WebClipperMetadataMutator.listAllHighlights(context)

    fun readClipBody(file: File): String =
        WebClipperStorageDao.readClipBody(file)

    fun resolveArchiveOutputFile(context: Context, clipFile: File): File =
        WebClipperStorageDao.resolveArchiveOutputFile(context, clipFile)

    fun attachArchivePath(context: Context, clipFile: File, archivePath: String) =
        WebClipperStorageDao.attachArchivePath(context, clipFile, archivePath)

    fun listClips(context: Context): List<WebClipRecord> =
        WebClipperStorageDao.listClips(context)

    fun moveToTrash(context: Context, record: WebClipRecord): File? =
        WebClipperTrashManager.moveToTrash(context, record)

    fun restoreFromTrash(context: Context, trashedFile: File): WebClipRecord? =
        WebClipperTrashManager.restoreFromTrash(context, trashedFile)

    fun listTrashedClips(context: Context): List<WebClipRecord> =
        WebClipperTrashManager.listTrashedClips(context)

    fun purgeExpiredTrash(context: Context): Int =
        WebClipperTrashManager.purgeExpiredTrash(context)

    fun emptyTrash(context: Context): Int =
        WebClipperTrashManager.emptyTrash(context)

    fun deleteClip(context: Context, record: WebClipRecord) =
        WebClipperTrashManager.deleteClip(context, record)

    fun parseClipFile(file: File): WebClipRecord? =
        WebClipperStorageDao.parseClipFile(file)

    suspend fun enqueueDurableUrlClip(
        context: Context,
        url: String,
        fallbackTitle: String? = null,
        baseTags: List<String> = emptyList(),
        initialHighlight: String? = null
    ): WebClipResult =
        WebClipperUrlClipper.enqueueDurableUrlClip(context, url, fallbackTitle, baseTags, initialHighlight)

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
    ): WebClipResult =
        WebClipperUrlClipper.clipUrl(context, url, fallbackTitle, baseTags, archivePath, createdIsoOverride, existingFileOverride, forceRefresh, clipTypeOverride)

    suspend fun captureManualScreenshot(
        context: Context,
        clip: WebClipRecord
    ): WebClipResult =
        WebClipperUrlClipper.captureManualScreenshot(context, clip)

    fun markClipFailed(context: Context, file: File, reason: String) =
        WebClipperUrlClipper.markClipFailed(context, file, reason)

    fun retryFailedClips(context: Context): Int =
        WebClipperUrlClipper.retryFailedClips(context)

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
    ): WebClipResult =
        WebClipperClipSaver.saveExtractedClip(context, url, extracted, baseTags, archivePath, createdIsoOverride, existingFileOverride, forceRefresh, clipTypeOverride, clipStatusOverride, screenshotFallbackPath, screenshotAlreadyAttempted)

    suspend fun saveQuickNoteBookmark(
        context: Context,
        title: String?,
        body: String,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult =
        WebClipperMediaBookmarkService.saveQuickNoteBookmark(context, title, body, tags, listIds)

    suspend fun saveImageBookmark(
        context: Context,
        imageUri: Uri,
        title: String? = null,
        note: String? = null,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult =
        WebClipperMediaBookmarkService.saveImageBookmark(context, imageUri, title, note, tags, listIds)

    suspend fun savePdfBookmark(
        context: Context,
        pdfUri: Uri,
        title: String? = null,
        tags: List<String> = emptyList(),
        listIds: List<String> = emptyList()
    ): WebClipResult =
        WebClipperMediaBookmarkService.savePdfBookmark(context, pdfUri, title, tags, listIds)

    internal fun parseNetscapeBookmarksHtml(html: String): List<ParsedNetscapeBookmark> =
        WebClipperImportExportService.parseNetscapeBookmarksHtml(html)

    suspend fun importNetscapeBookmarksHtml(
        context: Context,
        html: String,
        reuseFoldersAsTags: Boolean = true,
        enrichInBackground: Boolean = true
    ): BookmarkImportResult =
        WebClipperImportExportService.importNetscapeBookmarksHtml(context, html, reuseFoldersAsTags, enrichInBackground)

    suspend fun exportNetscapeBookmarksHtml(context: Context): File =
        WebClipperImportExportService.exportNetscapeBookmarksHtml(context)

    suspend fun exportHighlightsMarkdown(context: Context): File =
        WebClipperImportExportService.exportHighlightsMarkdown(context)

    suspend fun previewTidyUpTags(context: Context): TagTidyPlan =
        WebClipperImportExportService.previewTidyUpTags(context)

    suspend fun applyTidyUpTags(context: Context, plan: TagTidyPlan): TagTidyResult =
        WebClipperImportExportService.applyTidyUpTags(context, plan)

    suspend fun undoTidyUpTags(context: Context, previousTagsByPath: Map<String, List<String>>): Int =
        WebClipperImportExportService.undoTidyUpTags(context, previousTagsByPath)

    suspend fun lookupWaybackSnapshot(url: String): WaybackLookupResult =
        WebClipperExternalEnricher.lookupWaybackSnapshot(url)

    fun extractGitHubRepoSlug(url: String?): Pair<String, String>? =
        WebClipperExternalEnricher.extractGitHubRepoSlug(url)

    suspend fun enrichGitHubRepoClip(context: Context, record: WebClipRecord): GitHubRepoMetadata? =
        WebClipperExternalEnricher.enrichGitHubRepoClip(context, record)

    suspend fun searchClips(
        context: Context,
        scopedClips: List<WebClipRecord>,
        query: String,
        mode: BookmarkSearchMode = BookmarkSearchMode.HYBRID
    ): List<Pair<WebClipRecord, String?>> =
        WebClipperSearchService.searchClips(context, scopedClips, query, mode)

    fun searchClipsFullText(
        scopedClips: List<WebClipRecord>,
        query: String
    ): List<Pair<WebClipRecord, String?>> =
        WebClipperSearchService.searchClipsFullText(scopedClips, query)

    internal fun previewAiEnrichmentRequest(
        settings: WebClipperSettings,
        systemPromptOverride: String = settings.aiEnrichmentSystemPrompt,
        userPromptOverride: String = settings.aiEnrichmentPrompt,
        sampleExistingTags: List<String> = listOf("research", "android", "reading-list"),
        finalPromptOverride: String = settings.aiEnrichmentFinalPromptOverride
    ): Pair<String, String> =
        WebClipperAiPromptParser.previewAiEnrichmentRequest(settings, systemPromptOverride, userPromptOverride, sampleExistingTags, finalPromptOverride)

    internal fun resolveBookmarkFinalPrompt(
        override: String,
        title: String,
        excerpt: String,
        existingTags: List<String> = emptyList()
    ): String =
        WebClipperAiPromptParser.resolveBookmarkFinalPrompt(override, title, excerpt, existingTags)

    fun collectExistingTagVocabulary(context: Context, limit: Int = 500): List<String> =
        WebClipperAiPromptParser.collectExistingTagVocabulary(context, limit)

    internal fun buildAiEnrichmentPrompt(
        title: String,
        excerpt: String,
        template: String = DEFAULT_BOOKMARK_AI_ENRICHMENT_PROMPT,
        existingTags: List<String> = emptyList()
    ): String =
        WebClipperAiPromptParser.buildAiEnrichmentPrompt(title, excerpt, template, existingTags)

    internal fun prepareAiExcerpt(markdown: String, maxChars: Int = 0): String =
        WebClipperAiPromptParser.prepareAiExcerpt(markdown, maxChars)

    internal fun parseAiEnrichmentJson(
        rawOutput: String,
        maxTags: Int = DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS
    ): AiClipEnrichment? =
        WebClipperAiPromptParser.parseAiEnrichmentJson(rawOutput, maxTags)

    fun isClipAiEnriched(clip: WebClipRecord): Boolean =
        WebClipperAiEnricher.isClipAiEnriched(clip)

    fun isClipEligibleForAiEnrichment(clip: WebClipRecord): Boolean =
        WebClipperAiEnricher.isClipEligibleForAiEnrichment(clip)

    suspend fun isAiEnrichmentReady(context: Context): Boolean =
        WebClipperAiEnricher.isAiEnrichmentReady(context)

    suspend fun clearAiEnrichment(context: Context): Int =
        WebClipperAiEnricher.clearAiEnrichment(context)

    suspend fun enrichClipWithAiDetailed(context: Context, clip: WebClipRecord): AiEnrichmentOutcome =
        WebClipperAiEnricher.enrichClipWithAiDetailed(context, clip)

}
