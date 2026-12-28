package com.amresalehin.emregallery.pkm.webclipper

import com.amresalehin.emregallery.core.media.MediaClassifier
import com.amresalehin.emregallery.browser.downloader.GalleryDlEngine
import com.amresalehin.emregallery.browser.downloader.GalleryDlOptions
import com.amresalehin.emregallery.core.storage.OkHttpDownloader
import org.json.JSONObject
import java.util.Locale

internal object WebClipperDomExtractor {

    internal const val MAX_CLIP_MARKDOWN_CHARS = Int.MAX_VALUE

    const val DOM_MARKDOWN_EXTRACTOR_JS: String = """
        (function() {
            try {
                function meta(selectors) {
                    for (var i = 0; i < selectors.length; i++) {
                        var el = document.querySelector(selectors[i]);
                        if (el) {
                            var v = el.getAttribute('content') || el.getAttribute('datetime') || el.textContent || '';
                            v = v.trim();
                            if (v) return v;
                        }
                    }
                    return '';
                }
                function absUrl(raw) {
                    if (!raw) return '';
                    try { return new URL(raw, location.href).href; } catch (e) { return raw; }
                }
                function bestSrcsetUrl(srcset) {
                    if (!srcset) return '';
                    var s = srcset.trim(), i = 0, last = '';
                    while (i < s.length) {
                        while (i < s.length && (s[i] === ' ' || s[i] === '\t' || s[i] === '\n' || s[i] === ',')) i++;
                        if (i >= s.length) break;
                        var start = i;
                        while (i < s.length && !/\s/.test(s[i])) i++;
                        var u = s.slice(start, i).replace(/,+$/, '');
                        while (i < s.length && /\s/.test(s[i])) i++;
                        if (i < s.length && s[i] !== ',') { while (i < s.length && s[i] !== ',') i++; }
                        if (i < s.length && s[i] === ',') i++;
                        if (u && u.indexOf('data:') !== 0) last = u;
                    }
                    return last;
                }
                function resolveImgSrc(im) {
                    if (!im) return '';
                    var picSrc = '';
                    if (im.parentElement && im.parentElement.tagName && im.parentElement.tagName.toLowerCase() === 'picture') {
                        var sources = im.parentElement.querySelectorAll('source');
                        for (var si = 0; si < sources.length; si++) {
                            picSrc = bestSrcsetUrl(sources[si].getAttribute('srcset') || sources[si].getAttribute('data-srcset') || '');
                            if (picSrc) break;
                        }
                    }
                    return absUrl(
                        im.getAttribute('data-src') ||
                        im.getAttribute('data-original') ||
                        im.getAttribute('data-lazy-src') ||
                        picSrc ||
                        bestSrcsetUrl(im.getAttribute('srcset') || '') ||
                        bestSrcsetUrl(im.getAttribute('data-srcset') || '') ||
                        im.currentSrc ||
                        im.getAttribute('src') || ''
                    );
                }
                var title = meta(['meta[property="og:title"]', 'meta[name="twitter:title"]']) || (document.title || '').trim();
                var description = meta(['meta[property="og:description"]', 'meta[name="twitter:description"]', 'meta[name="description"]']);
                var linkImg = document.querySelector('link[rel="image_src"]');
                var image = absUrl(
                    meta([
                        'meta[property="og:image:secure_url"]',
                        'meta[property="og:image"]',
                        'meta[property="og:image:url"]',
                        'meta[name="og:image"]',
                        'meta[name="twitter:image"]',
                        'meta[name="twitter:image:src"]',
                        'meta[property="twitter:image"]',
                        'meta[itemprop="image"]'
                    ]) || (linkImg ? (linkImg.getAttribute('href') || '').trim() : '')
                );
                var author = meta(['meta[name="author"]', 'meta[property="article:author"]']);
                var siteName = meta(['meta[property="og:site_name"]']);
                var publishedIso = meta(['meta[property="article:published_time"]', 'meta[name="pubdate"]', 'time[datetime]']);

                var root = document.querySelector('article') ||
                    document.querySelector('[role="main"]') ||
                    document.querySelector('main') ||
                    document.querySelector('.post-content, .article-content, .entry-content, #content') ||
                    document.body;
                if (!image && root) {
                    var imgs = root.querySelectorAll('img');
                    for (var ii = 0; ii < imgs.length && ii < 12; ii++) {
                        var im = imgs[ii];
                        var cand = resolveImgSrc(im);
                        if (!cand || cand.indexOf('data:') === 0 || /\.svg(\?|$)/i.test(cand)) continue;
                        if (/(favicon|sprite|pixel|1x1|avatar|badge|icon)/i.test(cand)) continue;
                        var nw = im.naturalWidth || parseInt(im.getAttribute('width') || '0', 10) || 0;
                        var nh = im.naturalHeight || parseInt(im.getAttribute('height') || '0', 10) || 0;
                        if ((nw > 0 && nw < 120) || (nh > 0 && nh < 80)) continue;
                        image = cand;
                        break;
                    }
                }

                var clone = root ? root.cloneNode(true) : null;
                var markdown = '';
                if (clone) {
                    var noise = clone.querySelectorAll(
                        'script,style,noscript,template,svg,canvas,iframe,nav,footer,aside,form,button,input,select,textarea,' +
                        '[role="navigation"],[role="banner"],[role="contentinfo"],[aria-hidden="true"],' +
                        '.ad,.ads,.advertisement,.cookie,.cookie-banner,.newsletter,.social-share,.share-buttons,.comments,#comments'
                    );
                    for (var n = 0; n < noise.length; n++) {
                        if (noise[n].parentNode) noise[n].parentNode.removeChild(noise[n]);
                    }
                    function inlineText(node) {
                        if (!node) return '';
                        if (node.nodeType === 3) return node.nodeValue || '';
                        if (node.nodeType !== 1) return '';
                        var tag = node.tagName.toLowerCase();
                        if (tag === 'br') return '\n';
                        if (tag === 'code') return '`' + (node.textContent || '').trim() + '`';
                        if (tag === 'img') {
                            var src = resolveImgSrc(node);
                            if (!src || src.indexOf('data:') === 0) return '';
                            var alt = (node.getAttribute('alt') || 'image').replace(/[\[\]\n]/g, ' ').trim();
                            return '![' + alt + '](' + src + ')';
                        }
                        var acc = '';
                        for (var i = 0; i < node.childNodes.length; i++) acc += inlineText(node.childNodes[i]);
                        if (tag === 'a') {
                            var href = absUrl(node.getAttribute('href') || '');
                            var label = acc.replace(/\s+/g, ' ').trim();
                            if (label && href && /^https?:/i.test(href)) return '[' + label + '](' + href + ')';
                            return label;
                        }
                        if (tag === 'strong' || tag === 'b') {
                            var b = acc.trim();
                            return b ? '**' + b + '**' : '';
                        }
                        if (tag === 'em' || tag === 'i') {
                            var e = acc.trim();
                            return e ? '*' + e + '*' : '';
                        }
                        return acc;
                    }
                    var lines = [];
                    var blocks = clone.querySelectorAll('h1,h2,h3,h4,h5,h6,p,li,blockquote,pre,img,table,hr');
                    if (blocks.length === 0) {
                        markdown = (clone.innerText || clone.textContent || '').trim();
                    } else {
                        for (var j = 0; j < blocks.length; j++) {
                            var el = blocks[j];
                            if (el.closest('pre') && el.tagName.toLowerCase() !== 'pre') continue;
                            if (el.closest('table') && el.tagName.toLowerCase() !== 'table') continue;
                            var tag = el.tagName.toLowerCase();
                            if (tag === 'hr') {
                                lines.push('---');
                            } else if (tag === 'pre') {
                                var code = (el.textContent || '').replace(/\r\n/g, '\n').trimEnd();
                                if (code.trim()) lines.push('```\n' + code + '\n```');
                            } else if (tag === 'img') {
                                if (el.closest('p,li,blockquote')) continue;
                                var im = inlineText(el);
                                if (im) lines.push(im);
                            } else if (tag === 'table') {
                                var trs = el.querySelectorAll('tr');
                                var rows = [];
                                for (var r = 0; r < trs.length; r++) {
                                    var cells = trs[r].querySelectorAll('th,td');
                                    var rowVals = [];
                                    for (var c = 0; c < cells.length; c++) {
                                        rowVals.push(inlineText(cells[c]).replace(/\|/g, '\\|').replace(/\s+/g, ' ').trim());
                                    }
                                    if (rowVals.length > 0) rows.push(rowVals);
                                }
                                if (rows.length > 0) {
                                    var cols = rows[0].length;
                                    var tLines = [];
                                    tLines.push('| ' + rows[0].join(' | ') + ' |');
                                    var sep = [];
                                    for (var s = 0; s < cols; s++) sep.push('---');
                                    tLines.push('| ' + sep.join(' | ') + ' |');
                                    for (var r2 = 1; r2 < rows.length; r2++) {
                                        tLines.push('| ' + rows[r2].join(' | ') + ' |');
                                    }
                                    lines.push(tLines.join('\n'));
                                }
                            } else if (tag[0] === 'h' && tag.length === 2) {
                                var level = parseInt(tag[1], 10);
                                var ht = inlineText(el).replace(/\s+/g, ' ').trim();
                                if (ht) lines.push('#'.repeat(level) + ' ' + ht);
                            } else if (tag === 'li') {
                                var lt = inlineText(el).replace(/\s+/g, ' ').trim();
                                var isOl = el.parentElement && el.parentElement.tagName.toLowerCase() === 'ol';
                                if (lt) lines.push((isOl ? '1. ' : '- ') + lt);
                            } else if (tag === 'blockquote') {
                                var bt = inlineText(el).replace(/\s+/g, ' ').trim();
                                if (bt) lines.push('> ' + bt);
                            } else {
                                var pt = inlineText(el).replace(/\s+/g, ' ').trim();
                                if (pt && pt.length > 1) lines.push(pt);
                            }
                        }
                        markdown = lines.join('\n\n');
                    }
                }
                return JSON.stringify({
                    title: title,
                    description: description,
                    image: image,
                    author: author,
                    siteName: siteName,
                    publishedIso: publishedIso,
                    markdown: markdown.slice(0, 100000)
                });
            } catch (err) {
                return JSON.stringify({ title: '', description: '', image: '', author: '', siteName: '', publishedIso: '', markdown: '' });
            }
        })();
    """.trimIndent()

    fun parseExtractedJson(rawJson: String?): ExtractedWebPage {
        val json = runCatching { JSONObject(rawJson.orEmpty()) }.getOrNull()
            ?: return ExtractedWebPage(null, null, null, null, null, "")
        return ExtractedWebPage(
            title = json.optString("title").trim().ifEmpty { null },
            description = json.optString("description").trim().ifEmpty { null },
            imageUrl = json.optString("image").trim().ifEmpty { null },
            author = json.optString("author").trim().ifEmpty { null },
            siteName = json.optString("siteName").trim().ifEmpty { null },
            markdown = json.optString("markdown").trim().take(MAX_CLIP_MARKDOWN_CHARS),
            publishedIso = json.optString("publishedIso").trim().ifEmpty { null }
        )
    }

    /**
     * Produces a useful URL-only bookmark when the source is private, temporarily unavailable,
     * or blocks the app's unauthenticated fetch. The record remains refreshable.
     */
    internal fun createUnavailablePreview(url: String, fallbackTitle: String? = null): ExtractedWebPage {
        val domain = WebClipperNetworkGuard.extractDomain(url)
        return ExtractedWebPage(
            title = fallbackTitle?.trim()?.takeIf { it.isNotBlank() } ?: domain,
            description = "Preview unavailable. The page may require a signed-in session or may be temporarily unreachable. Open the link and refresh to retry extraction.",
            imageUrl = null,
            author = null,
            siteName = domain,
            markdown = url
        )
    }

    /**
     * Keeps a successful visual capture usable even when both the HTTP and WebView DOM
     * extractors fail. The original URL remains as minimal readable bookmark content.
     */
    internal fun attachScreenshotFallback(
        extracted: ExtractedWebPage?,
        screenshotPath: String?,
        url: String,
        fallbackTitle: String?,
        force: Boolean = false
    ): ExtractedWebPage? {
        val screenshot = screenshotPath?.takeIf { it.isNotBlank() } ?: return extracted
        if (!force && !extracted?.imageUrl.isNullOrBlank()) return extracted

        val domain = WebClipperNetworkGuard.extractDomain(url)
        val base = extracted ?: ExtractedWebPage(
            title = fallbackTitle?.trim()?.takeIf { it.isNotEmpty() } ?: domain,
            description = "A page screenshot was saved; text extraction was unavailable.",
            imageUrl = null,
            author = null,
            siteName = domain,
            markdown = url
        )
        return base.copy(
            imageUrl = screenshot,
            markdown = base.markdown.trim().ifBlank { url }
        )
    }

    internal fun resolveBookmarkThumbnailAfterCache(
        candidateThumbnail: String?,
        screenshotFallbackPath: String?,
        thumbnailCachedLocally: Boolean,
        downloadImagesOffline: Boolean
    ): String? {
        val candidate = candidateThumbnail?.trim()?.takeIf { it.isNotEmpty() }
        val screenshot = screenshotFallbackPath?.trim()?.takeIf { it.isNotEmpty() }
            ?: return candidate
        if (candidate == null) return screenshot
        if (thumbnailCachedLocally) return candidate

        val normalizedPath = candidate.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        val isSvg = normalizedPath.endsWith(".svg")
        val isRemote = candidate.startsWith("http://", ignoreCase = true) ||
            candidate.startsWith("https://", ignoreCase = true)
        val isLocalPath = candidate.startsWith("/") || candidate.startsWith("file:", ignoreCase = true)

        return when {
            isSvg -> screenshot
            isLocalPath -> screenshot
            downloadImagesOffline && isRemote -> screenshot
            else -> candidate
        }
    }

    internal fun resolveVideoFallbackThumbnail(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val ytId = MediaClassifier.extractYouTubeVideoId(url) ?: return null
        return "https://i.ytimg.com/vi/$ytId/mqdefault.jpg"
    }

    internal suspend fun tryExtractPreviewViaDownloader(
        url: String,
        useBrowserCookies: Boolean
    ): ExtractedWebPage? {
        if (!GalleryDlEngine.isAvailable()) return null
        val support = GalleryDlEngine.checkSupport(url)
        if (!support.isSupported) return null
        val cookies = if (useBrowserCookies) {
            OkHttpDownloader.sharedCookieJar.getCookieString(url).takeIf { it.isNotBlank() }
        } else {
            null
        }
        val result = GalleryDlEngine.extractMedia(
            url,
            GalleryDlOptions(cookies = cookies, timeoutSeconds = 20)
        )
        if (!result.success || result.items.isEmpty()) return null
        val first = result.items.first()
        val thumb = result.items.firstNotNullOfOrNull { item ->
            item.thumbnailUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
        } ?: first.url.takeIf { it.startsWith("http", ignoreCase = true) && !first.isVideo && !first.isAudio && !first.isStream }
        val title = result.pageTitle.takeIf { it.isNotBlank() } ?: first.title.takeIf { it.isNotBlank() }
        if (thumb.isNullOrBlank() && title.isNullOrBlank()) return null
        val domain = WebClipperNetworkGuard.extractDomain(url)
        val siteName = result.extractorName.takeIf { it.isNotBlank() } ?: domain
        val md = buildString {
            if (!thumb.isNullOrBlank()) {
                appendLine("![${title ?: siteName}]($thumb)")
                appendLine()
            }
            if (!title.isNullOrBlank()) {
                appendLine("**$title**")
                appendLine()
            }
            appendLine("**Source:** [$domain]($url)")
        }.trim()
        return ExtractedWebPage(
            title = title,
            description = first.source.takeIf { it.isNotBlank() }?.let { "Saved from $it" },
            imageUrl = thumb,
            author = first.metadata["uploader"]?.takeIf { it.isNotBlank() },
            siteName = siteName,
            markdown = md
        )
    }

    /**
     * Delegates to [ReadItLaterParsers.extractArticleWithJsoup] for full DOM Readability
     * scoring, JSON-LD metadata, tables, images, and indentation-preserving Markdown.
     */
    internal fun extractFromHtml(html: String, baseUrl: String? = null): ExtractedWebPage {
        return ReadItLaterParsers.extractArticleWithJsoup(html, baseUrl)
    }

}
