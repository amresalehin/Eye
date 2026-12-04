package com.amresalehin.emregallery.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeGridStyleTest {

    @Test
    fun normalizesCanonicalGridStyles() {
        assertEquals("square", normalizeHomeGridStyle("square"))
        assertEquals("masonry", normalizeHomeGridStyle("masonry"))
    }

    @Test
    fun acceptsLegacyGridStyleAliases() {
        assertEquals("square", normalizeHomeGridStyle("grid"))
        assertEquals("masonry", normalizeHomeGridStyle("mosaic"))
    }

    @Test
    fun fallsBackToThePersistedDefaultForUnknownValues() {
        assertEquals("square", normalizeHomeGridStyle(""))
        assertEquals("square", normalizeHomeGridStyle("unknown"))
    }
}
