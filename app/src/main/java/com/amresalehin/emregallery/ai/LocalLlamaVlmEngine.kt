package com.amresalehin.emregallery.ai

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

/**
 * Thread-safe singleton bridge to the native llama.cpp + libmtmd JNI runtime
 * (`libemre_llama_vlm.so`). Keeps the active model loaded across batch calls
 * and releases native memory on model switch, batch completion, or onTrimMemory.
 */
object LocalLlamaVlmEngine {

    private const val NATIVE_LIB_NAME = "emre_llama_vlm"
    private const val MEDIA_MARKER = "<__media__>"
    private const val DEFAULT_TIMEOUT_MS = 90_000L

    private val inferenceDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "emre-local-vlm").apply {
            priority = Thread.NORM_PRIORITY
            isDaemon = true
        }
    }.asCoroutineDispatcher()

    private val mutex = Mutex()

    @Volatile
    private var loadedHandle: Long = 0L

    @Volatile
    private var loadedModelId: String? = null

    @Volatile
    private var loadedModelPath: String? = null

    @Volatile
    private var loadedMmprojPath: String? = null

    private val nativeLoadResult: Result<Unit> by lazy {
        runCatching {
            // The arm64 runtime is compiled for ARMv8.2-A + FP16 + dot-product. Older cores
            // (e.g. Cortex-A53/A73 phones) would die with SIGILL on the first matmul, so
            // refuse to load instead of crashing the whole app.
            check(deviceCpuSupportsRuntime()) {
                "this device's CPU lacks the ARMv8.2 FP16/dot-product instructions required by the on-device AI runtime"
            }
            System.loadLibrary(NATIVE_LIB_NAME)
        }
    }

    private fun deviceCpuSupportsRuntime(): Boolean {
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        if (primaryAbi != "arm64-v8a") return true
        val cpuInfo = runCatching { File("/proc/cpuinfo").readText() }.getOrNull() ?: return true
        return cpuFeaturesSatisfyRuntime(cpuInfo)
    }

    /**
     * Pure parser for /proc/cpuinfo. Every "Features" line must advertise dot-product
     * (`asimddp`) and half-precision arithmetic (`asimdhp` or `fphp`). When no Features
     * line exists the check is inconclusive and the runtime is allowed.
     */
    internal fun cpuFeaturesSatisfyRuntime(cpuInfo: String): Boolean {
        val featureLines = cpuInfo.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("Features", ignoreCase = true) }
            .map { it.substringAfter(':', "").trim().split(Regex("\\s+")).toSet() }
            .toList()
        if (featureLines.isEmpty()) return true
        return featureLines.all { f ->
            "asimddp" in f && ("asimdhp" in f || "fphp" in f)
        }
    }

    val isNativeAvailable: Boolean
        get() = nativeLoadResult.isSuccess

    suspend fun generate(
        context: Context,
        spec: LocalVlmSpec,
        prompt: String,
        bitmap: Bitmap? = null,
        maxTokens: Int = spec.recommendedMaxTokens,
        temperature: Float = 0.2f,
        expectJson: Boolean = false,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): String {
        // withTimeoutOrNull (unlike catching TimeoutCancellationException) only reacts to *this*
        // timeout, so a caller's own timeout / cancellation is never masked as "timed out".
        val result = withTimeoutOrNull(timeoutMs) {
            withContext(inferenceDispatcher) {
                mutex.withLock {
                    generateLocked(context, spec, prompt, bitmap, maxTokens, temperature, expectJson)
                }
            }
        }
        return result ?: error("On-device analysis timed out after ${timeoutMs / 1000}s.")
    }

    private suspend fun generateLocked(
        context: Context,
        spec: LocalVlmSpec,
        prompt: String,
        bitmap: Bitmap?,
        maxTokens: Int,
        temperature: Float,
        expectJson: Boolean
    ): String {
        ensureNativeLoaded()

        val modelFile = LocalAiModelManager.getModelFile(context, spec)
        val mmprojFile = LocalAiModelManager.getMmprojFile(context, spec)
        require(LocalAiModelManager.isModelInstalled(context, spec)) {
            "${spec.displayName} is not downloaded. Open AI Settings to download it."
        }

        ensureModelLoadedLocked(
            modelId = spec.id,
            modelPath = modelFile.absolutePath,
            mmprojPath = mmprojFile.absolutePath,
            nCtx = spec.recommendedContextSize
        )

        val formattedPrompt = formatPromptForStyle(
            prompt = prompt,
            hasImage = bitmap != null,
            style = spec.promptStyle
        )

        val rgbBytes = bitmap?.let { bitmapToRgb24(it) }
        val width = bitmap?.width ?: 0
        val height = bitmap?.height ?: 0

        val currentHandle = loadedHandle
        // nativeGenerate blocks this (single) inference thread, so the cancel watcher must run on
        // a different dispatcher. It fires when the surrounding job is cancelled (user stop,
        // timeout) and flips the native abort flag so generation stops within a few ops instead
        // of running to completion.
        val rawBytes = coroutineScope {
            val finished = AtomicBoolean(false)
            val watcher = launch(Dispatchers.Default) {
                try {
                    awaitCancellation()
                } finally {
                    if (!finished.get()) {
                        runCatching { nativeCancel(currentHandle) }
                    }
                }
            }
            try {
                nativeGenerate(
                    handle = currentHandle,
                    formattedPrompt = formattedPrompt,
                    rgbImageBytes = rgbBytes,
                    imageWidth = width,
                    imageHeight = height,
                    maxTokens = maxTokens.coerceIn(32, 1024),
                    temperature = temperature.coerceIn(0.0f, 1.5f),
                    stopOnJsonComplete = expectJson
                )
            } finally {
                finished.set(true)
                watcher.cancel()
            }
        }
        coroutineContext.ensureActive()

        val rawOutput = (rawBytes ?: error("On-device inference failed (see logcat tag EmreLlamaVlm). The prompt may exceed the model context window."))
            .toString(Charsets.UTF_8)

        return stripThinkingTags(rawOutput).trim().also { cleaned ->
            if (cleaned.isEmpty()) {
                error("On-device model returned an empty response.")
            }
        }
    }

    suspend fun unload() = withContext(inferenceDispatcher) {
        mutex.withLock {
            unloadLocked()
        }
    }

    fun unloadAsync() {
        inferenceDispatcher.executor.execute {
            if (mutex.tryLock()) {
                try {
                    unloadLocked()
                } finally {
                    mutex.unlock()
                }
            }
        }
    }

    suspend fun unloadIfMatching(modelId: String) = withContext(inferenceDispatcher) {
        mutex.withLock {
            if (loadedModelId == modelId) {
                unloadLocked()
            }
        }
    }

    private fun ensureNativeLoaded() {
        nativeLoadResult.onFailure { cause ->
            error(
                "On-device AI native runtime ($NATIVE_LIB_NAME) is not bundled in this build: ${cause.message}"
            )
        }
    }

    private fun ensureModelLoadedLocked(
        modelId: String,
        modelPath: String,
        mmprojPath: String,
        nCtx: Int
    ) {
        if (loadedHandle != 0L &&
            loadedModelId == modelId &&
            loadedModelPath == modelPath &&
            loadedMmprojPath == mmprojPath
        ) {
            return
        }
        unloadLocked()

        val threads = computeOptimalThreadCount()
        val handle = nativeInit(
            modelPath = modelPath,
            mmprojPath = mmprojPath,
            nCtx = nCtx,
            nThreads = threads
        )
        if (handle == 0L) {
            error("Failed to initialize on-device model ($modelId). Check free RAM and model integrity.")
        }
        loadedHandle = handle
        loadedModelId = modelId
        loadedModelPath = modelPath
        loadedMmprojPath = mmprojPath
    }

    private fun unloadLocked() {
        val handle = loadedHandle
        if (handle != 0L) {
            runCatching { nativeFree(handle) }
        }
        loadedHandle = 0L
        loadedModelId = null
        loadedModelPath = null
        loadedMmprojPath = null
    }

    internal fun computeOptimalThreadCount(): Int {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        return (cores / 2).coerceIn(2, 6)
    }

    internal fun formatPromptForStyle(
        prompt: String,
        hasImage: Boolean,
        style: LocalVlmPromptStyle
    ): String {
        val mediaPrefix = if (hasImage) "$MEDIA_MARKER\n" else ""
        return when (style) {
            LocalVlmPromptStyle.CHATML_QWEN35_NO_THINK -> buildString {
                append("<|im_start|>user\n")
                append(mediaPrefix)
                append(prompt.trim())
                append("<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n")
            }
            LocalVlmPromptStyle.CHATML_QWEN25_VL,
            LocalVlmPromptStyle.CHATML_GENERIC -> buildString {
                append("<|im_start|>user\n")
                append(mediaPrefix)
                append(prompt.trim())
                append("<|im_end|>\n<|im_start|>assistant\n")
            }
            LocalVlmPromptStyle.CHATML_SMOLVLM -> buildString {
                append("<|im_start|>User:")
                if (hasImage) append(MEDIA_MARKER)
                append(prompt.trim())
                append("<end_of_utterance>\nAssistant:")
            }
        }
    }

    internal fun stripThinkingTags(raw: String): String {
        val withoutClosedThink = raw.replace(Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE), "")
        val withoutLeadingClose = withoutClosedThink.replace(Regex("""^\s*</think>\s*""", RegexOption.IGNORE_CASE), "")
        // A reasoning block cut off by the token limit never closes; drop it rather than leak it.
        val withoutOpenThink = withoutLeadingClose.replace(Regex("""<think>[\s\S]*$""", RegexOption.IGNORE_CASE), "")
        return withoutOpenThink.trim()
    }

    internal fun bitmapToRgb24(source: Bitmap): ByteArray {
        // Hardware bitmaps cannot be read with getPixels().
        val bitmap = if (source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false)
                ?: error("Could not read image pixels.")
        } else {
            source
        }
        try {
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val rgb = ByteArray(w * h * 3)
            var dst = 0
            for (px in pixels) {
                val a = (px ushr 24) and 0xFF
                var r = (px shr 16) and 0xFF
                var g = (px shr 8) and 0xFF
                var b = px and 0xFF
                if (a != 0xFF) {
                    // Composite transparent PNG/WebP pixels over white instead of leaving
                    // arbitrary (usually black) RGB under the alpha channel.
                    val inv = 255 - a
                    r = (r * a + 255 * inv + 127) / 255
                    g = (g * a + 255 * inv + 127) / 255
                    b = (b * a + 255 * inv + 127) / 255
                }
                rgb[dst++] = r.toByte()
                rgb[dst++] = g.toByte()
                rgb[dst++] = b.toByte()
            }
            return rgb
        } finally {
            if (bitmap !== source) bitmap.recycle()
        }
    }

    @JvmStatic
    private external fun nativeInit(
        modelPath: String,
        mmprojPath: String,
        nCtx: Int,
        nThreads: Int
    ): Long

    @JvmStatic
    private external fun nativeGenerate(
        handle: Long,
        formattedPrompt: String,
        rgbImageBytes: ByteArray?,
        imageWidth: Int,
        imageHeight: Int,
        maxTokens: Int,
        temperature: Float,
        stopOnJsonComplete: Boolean
    ): ByteArray?

    @JvmStatic
    private external fun nativeCancel(handle: Long)

    @JvmStatic
    private external fun nativeFree(handle: Long)
}
