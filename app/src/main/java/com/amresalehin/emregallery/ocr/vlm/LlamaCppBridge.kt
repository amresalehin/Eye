package com.amresalehin.emregallery.ocr.vlm

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * Pluggable native bridge for running multimodal GGUF OCR models via llama.cpp (`libmtmd`).
 *
 * Loads `libemre_llama_ocr.so` lazily when packaged in the APK. Keeping loading lazy ensures
 * JVM unit tests and non-native test builds run cleanly without requiring the native binary.
 */
interface DeepReadBackend {
    fun isAvailable(): Boolean

    fun extractDocument(
        modelPath: String,
        mmprojPath: String,
        imagePath: String,
        prompt: String,
        maxTokens: Int = 1024,
        threads: Int = 4
    ): String

    fun extractDocumentRgb(
        modelPath: String,
        mmprojPath: String,
        rgbBytes: ByteArray,
        width: Int,
        height: Int,
        prompt: String,
        maxTokens: Int = 1024,
        threads: Int = 4
    ): String {
        throw UnsupportedOperationException("RGB extraction is not implemented by this backend.")
    }

    fun generateText(
        modelPath: String,
        prompt: String,
        grammar: String? = null,
        maxTokens: Int = 1024,
        threads: Int = 4
    ): String {
        throw UnsupportedOperationException("Text-only generation is not implemented by this backend.")
    }

    fun release() {}
}

object LlamaCppBridge : DeepReadBackend {
    private const val NATIVE_LIB_NAME = "emre_llama_ocr"

    @Volatile
    private var loadAttempted = false

    @Volatile
    private var libraryLoaded = false

    @Volatile
    var customBackend: DeepReadBackend? = null

    private fun ensureLoaded(): Boolean {
        if (loadAttempted) return libraryLoaded
        synchronized(this) {
            if (!loadAttempted) {
                libraryLoaded = runCatching {
                    System.loadLibrary(NATIVE_LIB_NAME)
                    true
                }.getOrDefault(false)
                loadAttempted = true
            }
        }
        return libraryLoaded
    }

    override fun isAvailable(): Boolean =
        customBackend?.isAvailable() ?: ensureLoaded()

    override fun extractDocument(
        modelPath: String,
        mmprojPath: String,
        imagePath: String,
        prompt: String,
        maxTokens: Int,
        threads: Int
    ): String {
        customBackend?.let { backend ->
            return backend.extractDocument(modelPath, mmprojPath, imagePath, prompt, maxTokens, threads)
        }
        check(ensureLoaded()) {
            "On-device llama.cpp native runtime (lib$NATIVE_LIB_NAME.so) is not packaged in this build."
        }
        val decoded = BitmapFactory.decodeFile(imagePath)
            ?: error("Could not decode image at $imagePath for Deep Read.")
        return try {
            val rgb = bitmapToRgbBytes(decoded)
            nativeExtractDocumentRgb(
                modelPath = modelPath,
                mmprojPath = mmprojPath,
                rgbBytes = rgb,
                width = decoded.width,
                height = decoded.height,
                prompt = prompt,
                maxTokens = maxTokens,
                threads = threads
            )
        } finally {
            decoded.recycle()
        }
    }

    override fun extractDocumentRgb(
        modelPath: String,
        mmprojPath: String,
        rgbBytes: ByteArray,
        width: Int,
        height: Int,
        prompt: String,
        maxTokens: Int,
        threads: Int
    ): String {
        customBackend?.let { backend ->
            return backend.extractDocumentRgb(
                modelPath = modelPath,
                mmprojPath = mmprojPath,
                rgbBytes = rgbBytes,
                width = width,
                height = height,
                prompt = prompt,
                maxTokens = maxTokens,
                threads = threads
            )
        }
        check(ensureLoaded()) {
            "On-device llama.cpp native runtime (lib$NATIVE_LIB_NAME.so) is not packaged in this build."
        }
        return nativeExtractDocumentRgb(
            modelPath = modelPath,
            mmprojPath = mmprojPath,
            rgbBytes = rgbBytes,
            width = width,
            height = height,
            prompt = prompt,
            maxTokens = maxTokens,
            threads = threads
        )
    }

    override fun generateText(
        modelPath: String,
        prompt: String,
        grammar: String?,
        maxTokens: Int,
        threads: Int
    ): String {
        customBackend?.let { backend ->
            return backend.generateText(modelPath, prompt, grammar, maxTokens, threads)
        }
        check(ensureLoaded()) {
            "On-device llama.cpp native runtime (lib$NATIVE_LIB_NAME.so) is not packaged in this build."
        }
        return nativeGenerateText(
            modelPath = modelPath,
            prompt = prompt,
            grammar = grammar.orEmpty(),
            maxTokens = maxTokens,
            threads = threads
        )
    }

    override fun release() {
        customBackend?.release()
        if (libraryLoaded) {
            runCatching { nativeRelease() }
        }
    }

    internal fun bitmapToRgbBytes(bitmap: Bitmap): ByteArray {
        val argbBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        try {
            val width = argbBitmap.width
            val height = argbBitmap.height
            val pixels = IntArray(width * height)
            argbBitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val rgb = ByteArray(pixels.size * 3)
            var out = 0
            for (pixel in pixels) {
                rgb[out++] = ((pixel shr 16) and 0xFF).toByte()
                rgb[out++] = ((pixel shr 8) and 0xFF).toByte()
                rgb[out++] = (pixel and 0xFF).toByte()
            }
            return rgb
        } finally {
            if (argbBitmap !== bitmap) {
                argbBitmap.recycle()
            }
        }
    }

    @JvmStatic
    private external fun nativeExtractDocumentRgb(
        modelPath: String,
        mmprojPath: String,
        rgbBytes: ByteArray,
        width: Int,
        height: Int,
        prompt: String,
        maxTokens: Int,
        threads: Int
    ): String

    @JvmStatic
    private external fun nativeGenerateText(
        modelPath: String,
        prompt: String,
        grammar: String,
        maxTokens: Int,
        threads: Int
    ): String

    @JvmStatic
    private external fun nativeRelease()
}
