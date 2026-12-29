package com.amresalehin.emre.bookmarks

import android.content.Context
import okhttp3.OkHttpClient
import java.io.File

/**
 * Backward-compatible façade for the ReadItLater extraction and annotation pipeline.
 *
 * Delegates to focused internal modules in the same package:
 * - [BookmarkSiteParsers] (YouTube, Reddit, GitHub, and PDF URL dispatch)
 * - [BookmarkPdfParser] (PDF download, text/OCR extraction, thumbnail rendering)
 * - [BookmarkArticleExtractor] (Jsoup Readability scoring, StackExchange Q&A, noise pruning)
 * - [BookmarkHtmlToMarkdown] (recursive HTML-to-Markdown renderer)
 * - [BookmarkMetadataExtractor] (JSON-LD, OpenGraph, and `<meta>` extraction)
 * - [BookmarkImageCache] (offline hero and inline image caching)
 * - [BookmarkAnnotationsParser] (highlights and personal notes preservation)
 * - [BookmarkParserUtils] (shared HTTP, URL, srcset, timestamp, and hashing utilities)
 */
object BookmarkParsers {

    const val USER_HIGHLIGHTS_MARKER = BookmarkAnnotationsParser.USER_HIGHLIGHTS_MARKER
    const val USER_NOTES_MARKER = BookmarkAnnotationsParser.USER_NOTES_MARKER

    data class OfflineImageCacheResult(
        val thumbnailPathOrUrl: String?,
        val markdown: String,
        val thumbnailCachedLocally: Boolean = false
    )


    // -------------------------------------------------------------------------
    // Site-specific parsers
    // -------------------------------------------------------------------------

    fun tryParseSpecialUrl(
        context: Context,
        httpClient: OkHttpClient,
        url: String,
        clipId: String
    ): ExtractedWebPage? =
        BookmarkSiteParsers.tryParseSpecialUrl(context = context, httpClient = httpClient, url = url, clipId = clipId)

    internal fun extractYouTube(httpClient: OkHttpClient, url: String): ExtractedWebPage? =
        BookmarkSiteParsers.extractYouTube(httpClient = httpClient, url = url)

    internal fun extractReddit(httpClient: OkHttpClient, url: String): ExtractedWebPage? =
        BookmarkSiteParsers.extractReddit(httpClient = httpClient, url = url)

    internal fun parseRedditJson(rawJson: String, sourceUrl: String): ExtractedWebPage? =
        BookmarkSiteParsers.parseRedditJson(rawJson = rawJson, sourceUrl = sourceUrl)

    internal fun extractGitHubRepo(httpClient: OkHttpClient, url: String): ExtractedWebPage? =
        BookmarkSiteParsers.extractGitHubRepo(httpClient = httpClient, url = url)

    // -------------------------------------------------------------------------
    // PDF extraction & Content-Disposition parsing
    // -------------------------------------------------------------------------

    fun extractPdfUrl(
        context: Context,
        httpClient: OkHttpClient,
        url: String,
        clipId: String
    ): ExtractedWebPage? =
        BookmarkPdfParser.extractPdfUrl(context = context, httpClient = httpClient, url = url, clipId = clipId)

    fun extractPdfFromBytes(
        context: Context,
        bytes: ByteArray,
        url: String,
        clipId: String,
        suggestedFileName: String? = null
    ): ExtractedWebPage? =
        BookmarkPdfParser.extractPdfFromBytes(context = context, bytes = bytes, url = url, clipId = clipId, suggestedFileName = suggestedFileName)

    fun resolvePdfAssetFile(
        context: Context,
        url: String,
        clipId: String,
        suggestedFileName: String? = null
    ): File =
        BookmarkPdfParser.resolvePdfAssetFile(context = context, url = url, clipId = clipId, suggestedFileName = suggestedFileName)

    fun extractPdfFromFile(
        context: Context,
        pdfFile: File,
        url: String,
        clipId: String
    ): ExtractedWebPage? =
        BookmarkPdfParser.extractPdfFromFile(context = context, pdfFile = pdfFile, url = url, clipId = clipId)

    internal fun parseContentDispositionFileName(header: String?): String? =
        BookmarkPdfParser.parseContentDispositionFileName(header = header)

    // -------------------------------------------------------------------------
    // Jsoup Readability & HTML-to-Markdown
    // -------------------------------------------------------------------------

    fun extractArticleWithJsoup(html: String, baseUrl: String? = null): ExtractedWebPage =
        BookmarkArticleExtractor.extractArticleWithJsoup(html = html, baseUrl = baseUrl)

    // -------------------------------------------------------------------------
    // Offline image caching
    // -------------------------------------------------------------------------

    fun cacheClipImagesLocally(
        context: Context,
        httpClient: OkHttpClient,
        clipId: String,
        thumbnailUrl: String?,
        markdown: String,
        refererUrl: String? = null
    ): OfflineImageCacheResult =
        BookmarkImageCache.cacheClipImagesLocally(context = context, httpClient = httpClient, clipId = clipId, thumbnailUrl = thumbnailUrl, markdown = markdown, refererUrl = refererUrl)

    // -------------------------------------------------------------------------
    // User highlights & personal notes
    // -------------------------------------------------------------------------

    fun insertHighlightIntoBody(
        body: String,
        highlightText: String,
        note: String? = null,
        color: String = "yellow"
    ): String =
        BookmarkAnnotationsParser.insertHighlightIntoBody(body = body, highlightText = highlightText, note = note, color = color)

    fun extractUserAnnotations(body: String): PreservedUserAnnotations =
        BookmarkAnnotationsParser.extractUserAnnotations(body = body)

    fun mergeUserAnnotations(freshBody: String, preserved: PreservedUserAnnotations?): String =
        BookmarkAnnotationsParser.mergeUserAnnotations(freshBody = freshBody, preserved = preserved)

    fun parseHighlightsFromBody(
        body: String,
        clipFile: File? = null,
        clipTitle: String = "",
        clipDomain: String = "",
        clipUrl: String? = null
    ): List<ClipHighlight> =
        BookmarkAnnotationsParser.parseHighlightsFromBody(body = body, clipFile = clipFile, clipTitle = clipTitle, clipDomain = clipDomain, clipUrl = clipUrl)

    fun extractPersonalNoteText(body: String): String =
        BookmarkAnnotationsParser.extractPersonalNoteText(body = body)

    fun replacePersonalNoteInBody(body: String, newNote: String): String =
        BookmarkAnnotationsParser.replacePersonalNoteInBody(body = body, newNote = newNote)

    // -------------------------------------------------------------------------
    // Shared utilities
    // -------------------------------------------------------------------------

    internal fun parseFirstSrcsetUrl(srcset: String): String? =
        BookmarkParserUtils.parseFirstSrcsetUrl(srcset = srcset)
}
