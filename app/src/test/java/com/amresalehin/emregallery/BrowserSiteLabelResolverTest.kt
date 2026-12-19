package com.amresalehin.emregallery

import com.amresalehin.emregallery.data.BrowserSite
import com.amresalehin.emregallery.data.BrowserSiteLabelResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSiteLabelResolverTest {

    @Test
    fun extractsBrandFromSubdomainsAndMultiPartTlds() {
        assertEquals("Wikipedia", BrowserSiteLabelResolver.extractBrandFromDomain("en.wikipedia.org"))
        assertEquals("YouTube", BrowserSiteLabelResolver.extractBrandFromDomain("m.youtube.com"))
        assertEquals("Reddit", BrowserSiteLabelResolver.extractBrandFromDomain("old.reddit.com"))
        assertEquals("BBC", BrowserSiteLabelResolver.extractBrandFromDomain("news.bbc.co.uk"))
        assertEquals("Google Docs", BrowserSiteLabelResolver.extractBrandFromDomain("docs.google.com"))
        assertEquals("X", BrowserSiteLabelResolver.extractBrandFromDomain("mobile.x.com"))
    }

    @Test
    fun rejectsTransientLoadingAndRawUrlTitles() {
        assertFalse(BrowserSiteLabelResolver.isUsableTitle("Just a moment...", "example.com"))
        assertFalse(BrowserSiteLabelResolver.isUsableTitle("Loading...", "example.com"))
        assertFalse(BrowserSiteLabelResolver.isUsableTitle("about:blank", "example.com"))
        assertFalse(BrowserSiteLabelResolver.isUsableTitle("https://example.com/page", "example.com"))
        assertFalse(BrowserSiteLabelResolver.isUsableTitle("m.example.com/watch", "m.example.com"))
        assertTrue(BrowserSiteLabelResolver.isUsableTitle("Kotlin Coroutines Guide", "kotlinlang.org"))
    }

    @Test
    fun stripsUnreadNotificationBadgesFromPageTitles() {
        assertEquals(
            "Inbox - Gmail",
            BrowserSiteLabelResolver.cleanPageTitle("(12) Inbox - Gmail", "mail.google.com")
        )
        assertEquals(
            "Direct Messages",
            BrowserSiteLabelResolver.cleanPageTitle("[3+] Direct Messages", "x.com")
        )
    }

    @Test
    fun resolvesShortBrandLabelForShortcutTilesAndFullPageTitleForRecents() {
        val youtubeArticle = BrowserSite(
            url = "https://m.youtube.com/watch?v=abc",
            title = "Android Jetpack Compose Deep Dive - YouTube",
            domain = "m.youtube.com",
            siteName = "YouTube"
        )
        assertEquals("YouTube", BrowserSiteLabelResolver.resolveShortcutLabel(youtubeArticle))
        assertEquals(
            "Android Jetpack Compose Deep Dive - YouTube",
            BrowserSiteLabelResolver.resolveRecentTitle(youtubeArticle)
        )

        val stackOverflowWithoutSiteName = BrowserSite(
            url = "https://stackoverflow.com/questions/123",
            title = "How to fix WebView title callback - Stack Overflow",
            domain = "stackoverflow.com"
        )
        assertEquals("Stack Overflow", BrowserSiteLabelResolver.resolveShortcutLabel(stackOverflowWithoutSiteName))
        assertEquals(
            "How to fix WebView title callback - Stack Overflow",
            BrowserSiteLabelResolver.resolveRecentTitle(stackOverflowWithoutSiteName)
        )

        val savedCustomLabel = BrowserSite(
            url = "https://saved.example.com/home",
            title = "Saved Site",
            domain = "saved.example.com"
        )
        assertEquals("Saved Site", BrowserSiteLabelResolver.resolveShortcutLabel(savedCustomLabel))
    }

    @Test
    fun fallsBackCleanlyWhenTitleIsUnusable() {
        val loadingWiki = BrowserSite(
            url = "https://en.wikipedia.org/wiki/Android",
            title = "Loading...",
            domain = "en.wikipedia.org"
        )
        assertEquals("Wikipedia", BrowserSiteLabelResolver.resolveShortcutLabel(loadingWiki))
        assertEquals("Wikipedia", BrowserSiteLabelResolver.resolveRecentTitle(loadingWiki))
    }
}
