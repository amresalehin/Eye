package com.amresalehin.emregallery.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserDesktopSitePreferencesTest {

    @Test
    fun canonicalizesUrlsToOneSiteHost() {
        assertEquals(
            "example.com",
            normalizeBrowserDesktopSiteHost(" HTTPS://WWW.Example.COM:443/watch?v=1 ")
        )
        assertEquals("example.com", normalizeBrowserDesktopSiteHost("example.com/path"))
    }

    @Test
    fun ignoresTrailingDnsDotAndPortWhenMatchingSite() {
        assertEquals(
            "example.com",
            normalizeBrowserDesktopSiteHost("https://www.example.com.:8443/path")
        )
        assertEquals(
            "192.168.1.10",
            normalizeBrowserDesktopSiteHost("http://192.168.1.10:8080/")
        )
    }

    @Test
    fun rejectsNonWebAndMalformedTargets() {
        assertEquals(null, normalizeBrowserDesktopSiteHost(""))
        assertEquals(null, normalizeBrowserDesktopSiteHost("about:blank"))
        assertEquals(null, normalizeBrowserDesktopSiteHost("file:///storage/emulated/0/video.mp4"))
        assertEquals(null, normalizeBrowserDesktopSiteHost("https://"))
    }

    @Test
    fun decodesExplicitDesktopAndMobileOverrides() {
        val overrides = decodeBrowserDesktopSiteOverrides(
            setOf("youtube.com|1", "example.com|0", "invalid", "bad.com|yes")
        )
        assertTrue(overrides.getValue("youtube.com"))
        assertFalse(overrides.getValue("example.com"))
        assertEquals(2, overrides.size)
    }

    @Test
    fun savedSiteChoiceTakesPrecedenceOverGlobalDefault() {
        val overrides = mapOf("example.com" to false)
        assertFalse(resolveBrowserDesktopSiteMode("https://www.example.com/page", overrides, true))
        assertTrue(resolveBrowserDesktopSiteMode("other.com", overrides, true))
        assertFalse(resolveBrowserDesktopSiteMode("other.com", overrides, false))
        assertTrue(resolveBrowserDesktopSiteMode(null, overrides, true))
    }
}
