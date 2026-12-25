package com.amresalehin.emregallery.intelligence.ocr.vlm

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * Pluggable native bridge for running multimodal GGUF OCR models via llama.cpp (`libmtmd`).
 *
 * Loads `libemre_llama_ocr.so` lazily when packaged in the APK. Keeping loading lazy ensures
 * JVM unit tests and non-native test builds run cleanly without requiring the native binary.
 */
fun interface LlamaTokenCallback {
    /**
     * Receives a complete UTF-8 text chunk produced by native decoding.
     * Return `false` to cancel generation immediately.
     */
    fun onToken(piece: String): Boolean
}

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

    fun generateTextStream(
        modelPath: String,
        prompt: String,
        grammar: String? = null,
        maxTokens: Int = 1024,
        threads: Int = 4,
        temperature: Float = 0.6f,
        callback: LlamaTokenCallback
    ): String {
        val text = generateText(modelPath, prompt, grammar, maxTokens, threads)
        if (text.isNotEmpty()) {
            callback.onToken(text)
        }
        return text
    }

    fun release() {}
}

object LlamaCppBridge : DeepReadBackend {
    private const val NATIVE_LIB_NAME = "emre_llama_ocr"
    private const val MAX_DECODE_DIMENSION_PX = 4096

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
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imagePath, bounds)
        var sampleSize = 1
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            while (bounds.outWidth / sampleSize > MAX_DECODE_DIMENSION_PX ||
                bounds.outHeight / sampleSize > MAX_DECODE_DIMENSION_PX
            ) {
                sampleSize *= 2
            }
        }
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(imagePath, decodeOptions)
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

    override fun generateTextStream(
        modelPath: String,
        prompt: String,
        grammar: String?,
        maxTokens: Int,
        threads: Int,
        temperature: Float,
        callback: LlamaTokenCallback
    ): String {
        customBackend?.let { backend ->
            return backend.generateTextStream(
                modelPath = modelPath,
                prompt = prompt,
                grammar = grammar,
                maxTokens = maxTokens,
                threads = threads,
                temperature = temperature,
                callback = callback
            )
        }
        check(ensureLoaded()) {
            "On-device llama.cpp native runtime (lib$NATIVE_LIB_NAME.so) is not packaged in this build."
        }
        return nativeGenerateTextStream(
            modelPath = modelPath,
            prompt = prompt,
            grammar = grammar.orEmpty(),
            maxTokens = maxTokens,
            threads = threads,
            temperature = temperature,
            callback = callback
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
                ?: error("Failed to convert bitmap to ARGB_8888")
        }
        try {
            val width = argbBitmap.width
            val height = argbBitmap.height
            require(width > 0 && height > 0) { "Invalid bitmap dimensions: ${width}x${height}" }
            val rgbByteCount = width.toLong() * height.toLong() * 3L
            require(rgbByteCount <= Int.MAX_VALUE) {
                "Bitmap dimensions ${width}x${height} exceed maximum RGB buffer size"
            }
            val pixels = IntArray(width * height)
            argbBitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val rgb = ByteArray(rgbByteCount.toInt())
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
    private external fun nativeGenerateTextStream(
        modelPath: String,
        prompt: String,
        grammar: String,
        maxTokens: Int,
        threads: Int,
        temperature: Float,
        callback: LlamaTokenCallback
    ): String

    @JvmStatic
    private external fun nativeRelease()
}
