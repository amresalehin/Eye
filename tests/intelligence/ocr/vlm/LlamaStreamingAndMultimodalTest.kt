package com.amresalehin.emregallery.intelligence.ocr.vlm

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaStreamingAndMultimodalTest {

    @After
    fun tearDown() {
        LlamaCppBridge.customBackend = null
    }

    @Test
    fun `generateTextStream streams pieces and halts when callback returns false`() {
        val emitted = mutableListOf<String>()
        LlamaCppBridge.customBackend = object : DeepReadBackend {
            override fun isAvailable(): Boolean = true
            override fun extractDocument(
                modelPath: String,
                mmprojPath: String,
                imagePath: String,
                prompt: String,
                maxTokens: Int,
                threads: Int
            ): String = ""

            override fun generateTextStream(
                modelPath: String,
                prompt: String,
                grammar: String?,
                maxTokens: Int,
                threads: Int,
                temperature: Float,
                callback: LlamaTokenCallback
            ): String {
                val pieces = listOf("Hello ", "world ", "🌍", " ignored")
                val out = StringBuilder()
                for (p in pieces) {
                    if (!callback.onToken(p)) break
                    out.append(p)
                }
                return out.toString()
            }
        }

        val full = LlamaCppBridge.generateTextStream(
            modelPath = "/tmp/model.gguf",
            prompt = "Hi",
            callback = LlamaTokenCallback { piece ->
                emitted.add(piece)
                emitted.size < 3
            }
        )

        assertEquals(listOf("Hello ", "world ", "🌍"), emitted)
        assertEquals("Hello world ", full)
    }

    @Test
    fun `default generateTextStream falls back to generateText for legacy backends`() {
        val chunks = mutableListOf<String>()
        val legacyBackend = object : DeepReadBackend {
            override fun isAvailable(): Boolean = true
            override fun extractDocument(
                modelPath: String,
                mmprojPath: String,
                imagePath: String,
                prompt: String,
                maxTokens: Int,
                threads: Int
            ): String = ""

            override fun generateText(
                modelPath: String,
                prompt: String,
                grammar: String?,
                maxTokens: Int,
                threads: Int
            ): String = "Fallback answer"
        }

        val result = legacyBackend.generateTextStream(
            modelPath = "/tmp/m.gguf",
            prompt = "Test",
            callback = LlamaTokenCallback { piece ->
                chunks.add(piece)
                true
            }
        )

        assertEquals("Fallback answer", result)
        assertTrue(chunks == listOf("Fallback answer"))
    }
}
