package com.amresalehin.emregallery.ai.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.amresalehin.emregallery.ai.client.*
import com.amresalehin.emregallery.ai.settings.*

class TruncatedJsonTest {

    @Test
    fun closesStringAndObjectWhereTextStopped() {
        val c = TruncatedJson.repairCandidates("""{"title":"Sunset","description":"Golden sk""")
        assertEquals("""{"title":"Sunset","description":"Golden sk"}""", c.first())
    }

    @Test
    fun dropsHalfWrittenArrayElement() {
        val c = TruncatedJson.repairCandidates("""{"title":"A","tags":["Receipt","Shopping","Tot""")
        assertEquals("""{"title":"A","tags":["Receipt","Shopping"]}""", c.first())
    }

    @Test
    fun fallsBackToEarlierFieldWhenKeyOrValueIsDangling() {
        val dangling = TruncatedJson.repairCandidates("""{"a":1,"b":""")
        assertTrue(dangling.contains("""{"a":1}"""))
        val key = TruncatedJson.repairCandidates("""{"title":"A","descr""")
        assertTrue(key.contains("""{"title":"A"}"""))
    }

    @Test
    fun ignoresLeadingProseAndFences() {
        val c = TruncatedJson.repairCandidates("```json\n{\"a\":[1,2")
        assertEquals("""{"a":[1,2]}""", c.first())
    }

    @Test
    fun handlesDanglingEscape() {
        val c = TruncatedJson.repairCandidates("""{"d":"ends with backslash\""")
        assertEquals("""{"d":"ends with backslash"}""", c.first())
    }

    @Test
    fun noObjectMeansNoCandidates() {
        assertTrue(TruncatedJson.repairCandidates("no json here").isEmpty())
    }
}
