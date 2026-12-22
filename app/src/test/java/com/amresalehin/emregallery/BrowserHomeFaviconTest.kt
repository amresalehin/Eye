package com.amresalehin.emregallery

import com.amresalehin.emregallery.ui.browserFaviconUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserHomeFaviconTest {

    @Test
    fun buildsFaviconUrlFromSiteDomain() {
        assertEquals(
            "https://example.com/favicon.ico",
            browserFaviconUrl("example.com")
        )
    }

    @Test
    fun stripsWwwAndNormalizesHostCase() {
        assertEquals(
            "https://example.com/favicon.ico",
            browserFaviconUrl("WWW.Example.COM")
        )
    }

    @Test
    fun rejectsBlankOrMalformedHosts() {
        assertEquals("", browserFaviconUrl(""))
        assertEquals("", browserFaviconUrl("   "))
        assertEquals("", browserFaviconUrl("example.com/path"))
        assertEquals("", browserFaviconUrl("example.com?query=1"))
    }
}
