package com.amresalehin.emregallery

import com.amresalehin.emregallery.ai.AiMediaAnalysis
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.ai.LocalLlamaVlmEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAiPureLogicTest {

    private val goodCpu = "processor : 0\nFeatures : fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp\n"
    private val cortexA53 = "processor : 0\nFeatures : fp asimd evtstrm aes pmull sha1 sha2 crc32 cpuid\n"

    @Test
    fun cpuGuardRejectsCoresWithoutFp16AndDotProduct() {
        assertTrue(LocalLlamaVlmEngine.cpuFeaturesSatisfyRuntime(goodCpu))
        assertFalse(LocalLlamaVlmEngine.cpuFeaturesSatisfyRuntime(cortexA53))
        // one weak core is enough to make the SIGILL possible
        assertFalse(LocalLlamaVlmEngine.cpuFeaturesSatisfyRuntime(goodCpu + "processor : 1\nFeatures : fp asimd crc32\n"))
    }

    @Test
    fun cpuGuardIsInconclusiveWithoutFeaturesLine() {
        assertTrue(LocalLlamaVlmEngine.cpuFeaturesSatisfyRuntime("model name : something"))
    }

    @Test
    fun stripThinkingTagsDropsClosedAndUnclosedBlocks() {
        assertEquals("""{"a":1}""", LocalLlamaVlmEngine.stripThinkingTags("<think>plan</think>{\"a\":1}"))
        assertEquals("""{"a":1}""", LocalLlamaVlmEngine.stripThinkingTags("{\"a\":1}<think>cut off by the token lim"))
    }

    @Test
    fun semanticCatalogIsSplitToFitTheOnDeviceContextWindow() {
        val items = (1..120).map {
            AiMediaAnalysis(
                mediaUri = "content://m/$it",
                title = "Photo title number $it",
                description = "A fairly descriptive sentence about photo $it with several words in it.",
                tags = listOf("Tag One", "Tag Two", "Tag Three"),
                suggestedCollection = "Col"
            )
        }
        val budgetChars = (3072 - 384 - 320) * 3
        val batches = CustomAiClient().partitionByCharBudget(items, budgetChars)
        assertEquals(120, batches.sumOf { it.size })
        assertTrue(batches.size > 1)
        assertEquals(items, batches.flatten())
    }
}
