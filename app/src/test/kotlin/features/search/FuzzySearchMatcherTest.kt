package com.amresalehin.emregallery.search

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzySearchMatcherTest {

    @Test
    fun exactAndSubstringOutrankFuzzyMatches() {
        val exact = FuzzySearchMatcher.score("Mountain", "mountain")
        val prefix = FuzzySearchMatcher.score("Mountain_Sunset.mp4", "mount")
        val fuzzy = FuzzySearchMatcher.score("Mountain_Sunset.mp4", "mounatin")

        assertTrue(exact > prefix)
        assertTrue(prefix > fuzzy)
        assertTrue(fuzzy > 0)
    }

    @Test
    fun matchesTyposTranspositionsAndMissingLetters() {
        assertTrue(FuzzySearchMatcher.matches("Mountain_Sunset.mp4", "mounatin"))
        assertTrue(FuzzySearchMatcher.matches("Beach_Day.jpg", "bech"))
        assertTrue(FuzzySearchMatcher.matches("DCIM/Screenshots", "screnshot"))
        assertTrue(FuzzySearchMatcher.matches("Everest Base Camp entry permit", "evrest permt"))
        assertTrue(FuzzySearchMatcher.matches("Kolkata", "kolkta"))
    }

    @Test
    fun rejectsWildcardsAndUnrelatedStrings() {
        assertFalse(FuzzySearchMatcher.matches("Mount_Everest.jpg", "%"))
        assertFalse(FuzzySearchMatcher.matches("Beach_Day.jpg", "elephant"))
        assertFalse(FuzzySearchMatcher.matches("Camera", "xyz"))
    }

    @Test
    fun foldsLatinDiacriticsWhilePreservingNonLatinScripts() {
        assertTrue(FuzzySearchMatcher.matches("Café_Paris.jpg", "cafe"))
        assertTrue(FuzzySearchMatcher.matches("São Paulo Trip", "sao paulo"))
        assertTrue(FuzzySearchMatcher.matches("Résumé_2026.pdf", "resume"))
        assertTrue(FuzzySearchMatcher.matches("বাংলা রসিদ", "বাংলা"))
        assertTrue(FuzzySearchMatcher.matches("কলকাতা ছবি", "কলকাতা"))
        assertFalse(FuzzySearchMatcher.matches("বাংলা রসিদ", "হিন্দি"))
    }

    @Test
    fun scratchBufferReuseProducesConsistentEditDistances() {
        assertTrue(FuzzySearchMatcher.boundedDamerauLevenshtein("mounatin", "mountain", 2) == 1)
        assertTrue(FuzzySearchMatcher.boundedDamerauLevenshtein("bech", "beach", 1) == 1)
        assertTrue(FuzzySearchMatcher.boundedDamerauLevenshtein("cat", "dog", 1) > 1)
        assertTrue(FuzzySearchMatcher.boundedDamerauLevenshtein("screenshots", "screnshots", 2) == 1)
    }
}
