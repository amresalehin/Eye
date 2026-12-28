package com.amresalehin.emregallery.browser.web

import com.amresalehin.emregallery.browser.downloader.normalizeAndDeduplicateMediaInboxSearches
import com.amresalehin.emregallery.browser.downloader.normalizeMediaInboxSearchEntry
import com.amresalehin.emregallery.browser.downloader.normalizeDownloaderTargetUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloaderBrowserNavigationTest {

    @Test
    fun addsHttpsToBareDomains() {
        assertEquals("https://example.com", normalizeDownloaderTargetUrl("example.com"))
    }

    @Test
    fun preservesExplicitHttpSchemesAndPaths() {
        assertEquals(
            "https://example.com/watch?v=1",
            normalizeDownloaderTargetUrl("https://example.com/watch?v=1")
        )
        assertEquals(
            "http://example.com/page",
            normalizeDownloaderTargetUrl("http://example.com/page")
        )
    }


    @Test
    fun canonicalizesHistoryUrlsWithoutChangingCaseSensitivePaths() {
        assertEquals(
            "https://example.com/video?id=1#section",
            normalizeMediaInboxSearchEntry(" HTTPS://Example.COM:443/a/../video?id=1#section ")
        )
        assertEquals(
            "http://example.com/Path#fragment",
            normalizeMediaInboxSearchEntry("HTTP://EXAMPLE.COM:80/Path#fragment")
        )
        assertEquals(
            "https://example.com/Video",
            normalizeMediaInboxSearchEntry("example.com/Video")
        )
    }

    @Test
    fun deduplicatesEquivalentHistoryEntriesAndKeepsNewestFirst() {
        assertEquals(
            listOf(
                "https://example.com/video?id=1#top",
                "https://example.com/other"
            ),
            normalizeAndDeduplicateMediaInboxSearches(
                listOf(
                    "HTTPS://EXAMPLE.COM:443/video?id=1#top",
                    "https://example.com/video?id=1#top",
                    "https://example.com/other"
                )
            )
        )
    }

    @Test
    fun historyNormalizationKeepsBlankEntriesOut() {
        assertEquals("", normalizeMediaInboxSearchEntry("   "))
        assertEquals(
            listOf("https://example.com/"),
            normalizeAndDeduplicateMediaInboxSearches(listOf("", "  ", "example.com"))
        )
    }

    @Test
    fun trimsWhitespaceAndKeepsBlankInputBlank() {
        assertEquals("https://example.com", normalizeDownloaderTargetUrl("  example.com  "))
        assertEquals("", normalizeDownloaderTargetUrl("   "))
    }

    @Test
    fun browserZoomStepsAndClampsCleanly() {
        assertEquals(110, com.amresalehin.emregallery.browser.web.stepBrowserZoomPercent(100, 10))
        assertEquals(90, com.amresalehin.emregallery.browser.web.stepBrowserZoomPercent(100, -10))
        assertEquals(50, com.amresalehin.emregallery.browser.web.stepBrowserZoomPercent(50, -10))
        assertEquals(300, com.amresalehin.emregallery.browser.web.stepBrowserZoomPercent(300, 10))
        assertTrue(com.amresalehin.emregallery.browser.web.buildPageZoomScript(120).contains("120"))
        assertTrue(com.amresalehin.emregallery.browser.web.buildPageZoomScript(100).contains("100"))
    }

    @Test
    fun desktopModeRewritesMobileUrlsAndBuildsDesktopViewportScript() {
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            com.amresalehin.emregallery.browser.web.rewriteUrlForDesktopMode(
                "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
                desktopMode = true
            )
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/Android",
            com.amresalehin.emregallery.browser.web.rewriteUrlForDesktopMode(
                "https://en.m.wikipedia.org/wiki/Android",
                desktopMode = true
            )
        )
        assertEquals(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            com.amresalehin.emregallery.browser.web.rewriteUrlForDesktopMode(
                "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
                desktopMode = false
            )
        )
        assertTrue(com.amresalehin.emregallery.browser.web.buildDesktopViewportScript(true).contains("width=1280"))
        assertEquals("", com.amresalehin.emregallery.browser.web.buildDesktopViewportScript(false))
    }

    @Test
    fun mobilePinchZoomViewportScriptUnlocksZoomWhilePreservingMobileLayout() {
        val script = com.amresalehin.emregallery.browser.web.buildMobilePinchZoomViewportScript(true)
        assertTrue(script.contains("width=device-width"))
        assertTrue(script.contains("user-scalable=yes"))
        assertTrue(script.contains("maximum-scale=5.0"))
        assertTrue(script.contains("touchAction"))
        assertTrue(script.contains("MutationObserver"))
        assertEquals("", com.amresalehin.emregallery.browser.web.buildMobilePinchZoomViewportScript(false))
    }
}
