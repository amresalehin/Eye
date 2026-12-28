package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import okhttp3.OkHttpClient
import java.io.File

/**
 * Backward-compatible façade for the ReadItLater extraction and annotation pipeline.
 *
 * Delegates to focused internal modules in the same package:
 * - [ReadItLaterSpecialUrlParsers] (YouTube, Reddit, GitHub, and PDF URL dispatch)
 * - [ReadItLaterPdfParser] (PDF download, text/OCR extraction, thumbnail rendering)
 * - [ReadItLaterArticleExtractor] (Jsoup Readability scoring, StackExchange Q&A, noise pruning)
 * - [ReadItLaterHtmlToMarkdown] (recursive HTML-to-Markdown renderer)
 * - [ReadItLaterMetadataExtractor] (JSON-LD, OpenGraph, and `<meta>` extraction)
 * - [ReadItLaterImageCache] (offline hero and inline image caching)
 * - [ReadItLaterAnnotationsParser] (highlights and personal notes preservation)
 * - [ReadItLaterParserUtils] (shared HTTP, URL, srcset, timestamp, and hashing utilities)
 */
object ReadItLaterParsers {

    const val USER_HIGHLIGHTS_MARKER = ReadItLaterAnnotationsParser.USER_HIGHLIGHTS_MARKER
    const val USER_NOTES_MARKER = ReadItLaterAnnotationsParser.USER_NOTES_MARKER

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
        ReadItLaterSpecialUrlParsers.tryParseSpecialUrl(context = context, httpClient = httpClient, url = url, clipId = clipId)

    internal fun extractYouTube(httpClient: OkHttpClient, url: String): ExtractedWebPage? =
        ReadItLaterSpecialUrlParsers.extractYouTube(httpClient = httpClient, url = url)

    internal fun extractReddit(httpClient: OkHttpClient, url: String): ExtractedWebPage? =
        ReadItLaterSpecialUrlParsers.extractReddit(httpClient = httpClient, url = url)

    internal fun parseRedditJson(rawJson: String, sourceUrl: String): ExtractedWebPage? =
        ReadItLaterSpecialUrlParsers.parseRedditJson(rawJson = rawJson, sourceUrl = sourceUrl)

    internal fun extractGitHubRepo(httpClient: OkHttpClient, url: String): ExtractedWebPage? =
        ReadItLaterSpecialUrlParsers.extractGitHubRepo(httpClient = httpClient, url = url)

    // -------------------------------------------------------------------------
    // PDF extraction & Content-Disposition parsing
    // -------------------------------------------------------------------------

    fun extractPdfUrl(
        context: Context,
        httpClient: OkHttpClient,
        url: String,
        clipId: String
    ): ExtractedWebPage? =
        ReadItLaterPdfParser.extractPdfUrl(context = context, httpClient = httpClient, url = url, clipId = clipId)

    fun extractPdfFromBytes(
        context: Context,
        bytes: ByteArray,
        url: String,
        clipId: String,
        suggestedFileName: String? = null
    ): ExtractedWebPage? =
        ReadItLaterPdfParser.extractPdfFromBytes(context = context, bytes = bytes, url = url, clipId = clipId, suggestedFileName = suggestedFileName)

    internal fun parseContentDispositionFileName(header: String?): String? =
        ReadItLaterPdfParser.parseContentDispositionFileName(header = header)

    // -------------------------------------------------------------------------
    // Jsoup Readability & HTML-to-Markdown
    // -------------------------------------------------------------------------

    fun extractArticleWithJsoup(html: String, baseUrl: String? = null): ExtractedWebPage =
        ReadItLaterArticleExtractor.extractArticleWithJsoup(html = html, baseUrl = baseUrl)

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
        ReadItLaterImageCache.cacheClipImagesLocally(context = context, httpClient = httpClient, clipId = clipId, thumbnailUrl = thumbnailUrl, markdown = markdown, refererUrl = refererUrl)

    // -------------------------------------------------------------------------
    // User highlights & personal notes
    // -------------------------------------------------------------------------

    fun insertHighlightIntoBody(
        body: String,
        highlightText: String,
        note: String? = null,
        color: String = "yellow"
    ): String =
        ReadItLaterAnnotationsParser.insertHighlightIntoBody(body = body, highlightText = highlightText, note = note, color = color)

    fun extractUserAnnotations(body: String): PreservedUserAnnotations =
        ReadItLaterAnnotationsParser.extractUserAnnotations(body = body)

    fun mergeUserAnnotations(freshBody: String, preserved: PreservedUserAnnotations?): String =
        ReadItLaterAnnotationsParser.mergeUserAnnotations(freshBody = freshBody, preserved = preserved)

    fun parseHighlightsFromBody(
        body: String,
        clipFile: File? = null,
        clipTitle: String = "",
        clipDomain: String = "",
        clipUrl: String? = null
    ): List<ClipHighlight> =
        ReadItLaterAnnotationsParser.parseHighlightsFromBody(body = body, clipFile = clipFile, clipTitle = clipTitle, clipDomain = clipDomain, clipUrl = clipUrl)

    fun extractPersonalNoteText(body: String): String =
        ReadItLaterAnnotationsParser.extractPersonalNoteText(body = body)

    fun replacePersonalNoteInBody(body: String, newNote: String): String =
        ReadItLaterAnnotationsParser.replacePersonalNoteInBody(body = body, newNote = newNote)

    // -------------------------------------------------------------------------
    // Shared utilities
    // -------------------------------------------------------------------------

    internal fun parseFirstSrcsetUrl(srcset: String): String? =
        ReadItLaterParserUtils.parseFirstSrcsetUrl(srcset = srcset)
}
