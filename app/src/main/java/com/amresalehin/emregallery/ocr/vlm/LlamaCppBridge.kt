package com.amresalehin.emregallery.ocr.vlm

/**
 * Pluggable native bridge for running multimodal GGUF OCR models via llama.cpp (`mtmd`).
 *
 * Loads `libemre_llama_ocr.so` lazily when present in `jniLibs/arm64-v8a/`. Keeping loading
 * lazy ensures the base APK compiles and runs cleanly even when the optional native llama.cpp
 * binary has not been packaged yet.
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
        return nativeExtractDocument(modelPath, mmprojPath, imagePath, prompt, maxTokens, threads)
    }

    @JvmStatic
    private external fun nativeExtractDocument(
        modelPath: String,
        mmprojPath: String,
        imagePath: String,
        prompt: String,
        maxTokens: Int,
        threads: Int
    ): String
}
