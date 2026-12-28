package com.amresalehin.emregallery.pkm.webclipper

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Jsoup DOM Readability scoring, boilerplate noise pruning, StackExchange Q&A extraction,
 * and hero-image resolution.
 */
internal object ReadItLaterArticleExtractor {

    private val NEGATIVE_HINT_REGEX = Regex(
        """(comment|combx|disqus|foot|header|menu|meta|nav|rss|shoutbox|sidebar|sponsor|ad-break|agegate|pagination|pager|popup|promo|related|recommend|share|social|cookie|consent|newsletter|subscribe|modal|banner|breadcrumb|toolbar|widget)""",
        RegexOption.IGNORE_CASE
    )

    private val POSITIVE_HINT_REGEX = Regex(
        """(article|body|content|entry|hentry|main|page|post|story|text|blog|markdown|prose|wiki|readme)""",
        RegexOption.IGNORE_CASE
    )

    fun extractArticleWithJsoup(html: String, baseUrl: String? = null): ExtractedWebPage {
        val doc = Jsoup.parse(html, baseUrl.orEmpty())
        val jsonLd = ReadItLaterMetadataExtractor.extractJsonLdMetadata(doc)

        val title = ReadItLaterParserUtils.firstNonBlank(
            ReadItLaterMetadataExtractor.metaContent(doc, "property", "og:title"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "twitter:title"),
            jsonLd.title,
            doc.selectFirst("h1")?.text()?.trim(),
            doc.title().trim()
        )
        val description = ReadItLaterParserUtils.firstNonBlank(
            ReadItLaterMetadataExtractor.metaContent(doc, "property", "og:description"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "twitter:description"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "description"),
            jsonLd.description
        )
        val rawImage = ReadItLaterParserUtils.firstNonBlank(
            ReadItLaterMetadataExtractor.metaContent(doc, "property", "og:image:secure_url"),
            ReadItLaterMetadataExtractor.metaContent(doc, "property", "og:image"),
            ReadItLaterMetadataExtractor.metaContent(doc, "property", "og:image:url"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "og:image"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "twitter:image"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "twitter:image:src"),
            ReadItLaterMetadataExtractor.metaContent(doc, "property", "twitter:image"),
            ReadItLaterMetadataExtractor.metaContent(doc, "itemprop", "image"),
            doc.selectFirst("link[rel=image_src]")?.attr("href")?.trim()?.takeIf { it.isNotBlank() },
            jsonLd.imageUrl
        )
        var imageUrl = ReadItLaterParserUtils.resolveUrl(baseUrl, rawImage)
        val author = ReadItLaterParserUtils.firstNonBlank(
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "author"),
            ReadItLaterMetadataExtractor.metaContent(doc, "property", "article:author"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "twitter:creator"),
            jsonLd.author
        )
        val siteName = ReadItLaterParserUtils.firstNonBlank(
            ReadItLaterMetadataExtractor.metaContent(doc, "property", "og:site_name"),
            jsonLd.siteName
        )
        val publishedIso = ReadItLaterParserUtils.firstNonBlank(
            ReadItLaterMetadataExtractor.metaContent(doc, "property", "article:published_time"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "pubdate"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "publishdate"),
            ReadItLaterMetadataExtractor.metaContent(doc, "name", "date"),
            doc.selectFirst("time[datetime]")?.attr("datetime")?.trim(),
            jsonLd.publishedIso
        )

        val domain = WebClipperEngine.extractDomain(baseUrl)
        val workDoc = doc.clone()

        // Site-specific DOM cleanup for Wikipedia & StackExchange
        if (domain.contains("wikipedia.org")) {
            workDoc.select(".mw-editsection, .navbox, .vertical-navbox, .reflist, .sistersitebox, .metadata, sup.reference, .hatnote, #toc, .toc").remove()
        }
        val stackExchangeMd = if (isStackExchangeDomain(domain)) {
            extractStackExchangeMarkdown(workDoc, baseUrl)
        } else {
            null
        }

        val markdown = if (!stackExchangeMd.isNullOrBlank()) {
            stackExchangeMd
        } else {
            pruneNoise(workDoc)
            val contentRoot = selectBestContentRoot(workDoc)
            if (imageUrl.isNullOrBlank()) {
                imageUrl = extractHeroImageFromElement(contentRoot, baseUrl)
            }
            val rawMd = ReadItLaterHtmlToMarkdown.renderElementToMarkdown(contentRoot, baseUrl)
            ReadItLaterHtmlToMarkdown.normalizeMarkdownSpacing(rawMd)
        }.take(ReadItLaterParserUtils.MAX_CLIP_MARKDOWN_CHARS)

        val fallbackDesc = description ?: markdown
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.length > 40 && !it.startsWith("#") && !it.startsWith("![") && !it.startsWith("```") }
            ?.take(220)

        return ExtractedWebPage(
            title = title,
            description = fallbackDesc,
            imageUrl = imageUrl,
            author = author,
            siteName = siteName,
            publishedIso = publishedIso,
            markdown = markdown
        )
    }

    private fun extractHeroImageFromElement(root: Element, baseUrl: String?): String? {
        for (img in root.select("img")) {
            val pictureSource = img.parent()
                ?.takeIf { it.tagName().equals("picture", ignoreCase = true) }
                ?.select("source")
                ?.firstNotNullOfOrNull { s ->
                    ReadItLaterParserUtils.parseFirstSrcsetUrl(s.attr("srcset")) ?: ReadItLaterParserUtils.parseFirstSrcsetUrl(s.attr("data-srcset"))
                }
            val rawSrc = ReadItLaterParserUtils.firstNonBlank(
                img.attr("data-src"),
                img.attr("data-original"),
                img.attr("data-lazy-src"),
                pictureSource,
                ReadItLaterParserUtils.parseFirstSrcsetUrl(img.attr("srcset")),
                ReadItLaterParserUtils.parseFirstSrcsetUrl(img.attr("data-srcset")),
                img.attr("src")
            ) ?: continue
            val resolved = ReadItLaterParserUtils.resolveUrl(baseUrl, rawSrc) ?: continue
            if (!resolved.startsWith("http://", true) && !resolved.startsWith("https://", true)) continue
            val lower = resolved.lowercase(Locale.ROOT)
            if (lower.substringBefore('?').endsWith(".svg")) continue
            if (listOf("favicon", "sprite", "pixel", "1x1", "avatar", "badge", "emoji", "/icons/").any { lower.contains(it) }) {
                continue
            }
            val w = img.attr("width").filter { it.isDigit() }.toIntOrNull()
            val h = img.attr("height").filter { it.isDigit() }.toIntOrNull()
            if ((w != null && w < 120) || (h != null && h < 80)) continue
            return resolved
        }
        return null
    }

    private fun isStackExchangeDomain(domain: String): Boolean {
        return domain == "stackoverflow.com" ||
            domain == "superuser.com" ||
            domain == "serverfault.com" ||
            domain == "askubuntu.com" ||
            domain.endsWith(".stackexchange.com")
    }

    private fun extractStackExchangeMarkdown(doc: Document, baseUrl: String?): String? {
        val questionBody = doc.selectFirst("#question .js-post-body, .question .s-prose") ?: return null
        val sb = StringBuilder()
        sb.appendLine("## Question")
        sb.appendLine()
        sb.appendLine(ReadItLaterHtmlToMarkdown.normalizeMarkdownSpacing(ReadItLaterHtmlToMarkdown.renderElementToMarkdown(questionBody, baseUrl)))
        val answers = doc.select("#answers .answer")
        if (answers.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("## Top Answers")
            answers.forEachIndexed { idx, ans ->
                val isAccepted = ans.hasClass("accepted-answer")
                val votes = ans.selectFirst(".js-vote-count")?.text()?.trim().orEmpty()
                val ansBody = ans.selectFirst(".js-post-body, .s-prose") ?: return@forEachIndexed
                val badge = buildString {
                    append("### Answer ${idx + 1}")
                    if (isAccepted) append(" ✓ Accepted")
                    if (votes.isNotBlank()) append(" ($votes votes)")
                }
                sb.appendLine()
                sb.appendLine(badge)
                sb.appendLine()
                sb.appendLine(ReadItLaterHtmlToMarkdown.normalizeMarkdownSpacing(ReadItLaterHtmlToMarkdown.renderElementToMarkdown(ansBody, baseUrl)))
            }
        }
        return sb.toString().trim().takeIf { it.length > 60 }
    }

    private fun pruneNoise(doc: Document) {
        doc.select(
            "script, style, noscript, template, svg, canvas, iframe, nav, footer, aside, form, button, input, select, textarea, dialog, " +
                "[role=navigation], [role=banner], [role=contentinfo], [role=complementary], [aria-hidden=true], [hidden]"
        ).remove()

        // Remove obvious ad/cookie/share/comment blocks without deleting the main article
        val candidates = doc.select("div, section, ul, ol")
        for (el in candidates) {
            if (el.parent() == null) continue
            val idClass = "${el.id()} ${el.className()}"
            if (idClass.isBlank()) continue
            if (NEGATIVE_HINT_REGEX.containsMatchIn(idClass) && !POSITIVE_HINT_REGEX.containsMatchIn(idClass)) {
                val textLen = el.text().length
                val pCount = el.select("p").size
                if (textLen < 600 || pCount <= 1) {
                    el.remove()
                }
            }
        }
    }

    private fun selectBestContentRoot(doc: Document): Element {
        val body = doc.body() ?: return doc
        val candidates = LinkedHashSet<Element>()
        candidates.addAll(body.select("article, main, [role=main], .post-content, .article-content, .entry-content, #mw-content-text, #content"))
        body.select("p").forEach { p ->
            if (p.text().length >= 40) {
                p.parent()?.let { candidates.add(it) }
                p.parent()?.parent()?.let { candidates.add(it) }
            }
        }
        if (candidates.isEmpty()) return body

        var best: Element = body
        var bestScore = Double.NEGATIVE_INFINITY
        for (el in candidates) {
            if (el.tagName().equals("body", ignoreCase = true) || el.tagName().equals("html", ignoreCase = true)) continue
            val text = el.text().trim()
            if (text.length < 80) continue
            val linkTextLen = el.select("a").sumOf { it.text().length }
            val linkDensity = linkTextLen.toDouble() / max(1, text.length).toDouble()
            if (linkDensity > 0.65) continue

            val pCount = el.select("p").count { it.text().trim().length >= 25 }
            val commaCount = text.count { it == ',' }
            val codeBonus = el.select("pre").size * 35.0
            val idClass = "${el.id()} ${el.className()}"
            var score = min(text.length.toDouble(), 15_000.0) * 0.08 + pCount * 22.0 + commaCount * 1.5 + codeBonus
            if (el.tagName().equals("article", ignoreCase = true) || el.tagName().equals("main", ignoreCase = true)) {
                score += 60.0
            }
            if (POSITIVE_HINT_REGEX.containsMatchIn(idClass)) score += 40.0
            if (NEGATIVE_HINT_REGEX.containsMatchIn(idClass)) score -= 50.0
            score *= (1.0 - linkDensity * 0.7)

            if (score > bestScore) {
                bestScore = score
                best = el
            }
        }
        return best
    }
}
