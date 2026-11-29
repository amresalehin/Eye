package com.amresalehin.emregallery.ai

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext
import java.util.concurrent.Executors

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
        runCatching { System.loadLibrary(NATIVE_LIB_NAME) }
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
    ): String = try {
        withTimeout(timeoutMs) {
            withContext(inferenceDispatcher) {
                mutex.withLock {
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
                    val cancelHook = coroutineContext[Job]?.invokeOnCompletion { cause ->
                        if (cause is CancellationException && currentHandle != 0L) {
                            runCatching { nativeCancel(currentHandle) }
                        }
                    }
                    val rawBytes = try {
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
                        cancelHook?.dispose()
                    }
                    coroutineContext.ensureActive()

                    val rawOutput = (rawBytes ?: error("On-device inference returned null output."))
                        .toString(Charsets.UTF_8)

                    stripThinkingTags(rawOutput).trim().also { cleaned ->
                        if (cleaned.isEmpty()) {
                            error("On-device model returned an empty response.")
                        }
                    }
                }
            }
        }
    } catch (_: TimeoutCancellationException) {
        error("On-device analysis timed out after ${timeoutMs / 1000}s.")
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
        return withoutLeadingClose.trim()
    }

    internal fun bitmapToRgb24(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val rgb = ByteArray(w * h * 3)
        var dst = 0
        for (px in pixels) {
            rgb[dst++] = ((px shr 16) and 0xFF).toByte()
            rgb[dst++] = ((px shr 8) and 0xFF).toByte()
            rgb[dst++] = (px and 0xFF).toByte()
        }
        return rgb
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
