package com.amresalehin.emregallery.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class LocalVlmPromptStyle {
    CHATML_QWEN35_NO_THINK,
    CHATML_QWEN25_VL,
    CHATML_SMOLVLM,
    CHATML_GENERIC
}

data class LocalVlmSpec(
    val id: String,
    val displayName: String,
    val quantLabel: String,
    val modelFilename: String,
    val modelUrl: String,
    val modelExpectedBytes: Long,
    val mmprojFilename: String,
    val mmprojUrl: String,
    val mmprojExpectedBytes: Long,
    val recommendedContextSize: Int = 3072,
    val recommendedMaxImageDimension: Int = 512,
    val recommendedMaxTokens: Int = 512,
    val promptStyle: LocalVlmPromptStyle = LocalVlmPromptStyle.CHATML_GENERIC,
    val isCustom: Boolean = false
) {
    val totalExpectedBytes: Long
        get() = modelExpectedBytes + mmprojExpectedBytes

    val providerBaseUrl: String
        get() = "$LOCAL_PROVIDER_URL_PREFIX$id"

    val providerModelLabel: String
        get() = if (quantLabel.isNotBlank()) "${LocalVlmRegistry.LOCAL_PROVIDER_DISPLAY_NAME} · $quantLabel" else LocalVlmRegistry.LOCAL_PROVIDER_DISPLAY_NAME

    companion object {
        const val LOCAL_PROVIDER_URL_PREFIX = "local://"
    }
}

/**
 * Registry of supported on-device Vision-Language Models (GGUF + mmproj)
 * backed by official ggml-org and unsloth Hugging Face repositories, plus
 * optional user-imported GGUF models.
 */
object LocalVlmRegistry {

    const val LOCAL_PROVIDER_DISPLAY_NAME = "On-Device"
    private const val CUSTOM_REGISTRY_FILE = "custom_local_models.json"

    val builtInModels: List<LocalVlmSpec> = listOf(
        LocalVlmSpec(
            id = "local_smolvlm_500m",
            displayName = "SmolVLM 500M",
            quantLabel = "Q8_0",
            modelFilename = "SmolVLM-500M-Instruct-Q8_0.gguf",
            modelUrl = "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/SmolVLM-500M-Instruct-Q8_0.gguf",
            modelExpectedBytes = 437_000_000L,
            mmprojFilename = "mmproj-SmolVLM-500M-Instruct-Q8_0.gguf",
            mmprojUrl = "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/mmproj-SmolVLM-500M-Instruct-Q8_0.gguf",
            mmprojExpectedBytes = 109_000_000L,
            recommendedContextSize = 2048,
            recommendedMaxImageDimension = 384,
            recommendedMaxTokens = 224,
            promptStyle = LocalVlmPromptStyle.CHATML_SMOLVLM
        ),
        LocalVlmSpec(
            id = "local_qwen35_2b",
            displayName = "Qwen 3.5 2B",
            quantLabel = "Q4_K_M",
            modelFilename = "Qwen3.5-2B-Q4_K_M.gguf",
            modelUrl = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B-Q4_K_M.gguf",
            modelExpectedBytes = 1_280_000_000L,
            mmprojFilename = "mmproj-BF16.gguf",
            mmprojUrl = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/main/mmproj-BF16.gguf",
            mmprojExpectedBytes = 671_000_000L,
            recommendedContextSize = 3072,
            recommendedMaxImageDimension = 384,
            recommendedMaxTokens = 256,
            promptStyle = LocalVlmPromptStyle.CHATML_QWEN35_NO_THINK
        ),
        LocalVlmSpec(
            id = "local_qwen25vl_3b",
            displayName = "Qwen2.5-VL 3B",
            quantLabel = "Q4_K_M",
            modelFilename = "Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
            modelUrl = "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
            modelExpectedBytes = 1_930_000_000L,
            mmprojFilename = "mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf",
            mmprojUrl = "https://huggingface.co/ggml-org/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf",
            mmprojExpectedBytes = 845_000_000L,
            recommendedContextSize = 3072,
            recommendedMaxImageDimension = 384,
            recommendedMaxTokens = 256,
            promptStyle = LocalVlmPromptStyle.CHATML_QWEN25_VL
        )
    )

    fun extractModelIdFromBaseUrl(rawBaseUrl: String): String? {
        val trimmed = rawBaseUrl.trim()
        if (!trimmed.startsWith(LocalVlmSpec.LOCAL_PROVIDER_URL_PREFIX, ignoreCase = true)) {
            return null
        }
        return trimmed.substring(LocalVlmSpec.LOCAL_PROVIDER_URL_PREFIX.length)
            .trim()
            .trim('/')
            .takeIf { it.isNotBlank() }
    }

    fun isLocalBaseUrl(rawBaseUrl: String): Boolean = extractModelIdFromBaseUrl(rawBaseUrl) != null

    fun allModels(context: Context): List<LocalVlmSpec> =
        builtInModels + loadCustomModels(context)

    fun findById(context: Context, modelId: String): LocalVlmSpec? =
        builtInModels.firstOrNull { it.id == modelId }
            ?: loadCustomModels(context).firstOrNull { it.id == modelId }

    fun findByBaseUrl(context: Context, baseUrl: String): LocalVlmSpec? {
        val id = extractModelIdFromBaseUrl(baseUrl) ?: return null
        return findById(context, id)
    }

    @Synchronized
    fun loadCustomModels(context: Context): List<LocalVlmSpec> {
        val file = File(LocalAiModelManager.getRootDir(context), CUSTOM_REGISTRY_FILE)
        if (!file.isFile) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("displayName").trim()
                    val modelFile = obj.optString("modelFilename").trim()
                    val mmprojFile = obj.optString("mmprojFilename").trim()
                    if (id.isBlank() || name.isBlank() || modelFile.isBlank() || mmprojFile.isBlank()) continue
                    // These values become File(dir, name): reject anything that could escape the model folder.
                    if (!isSafePathSegment(id) || !isSafePathSegment(modelFile) || !isSafePathSegment(mmprojFile)) continue
                    val style = runCatching {
                        LocalVlmPromptStyle.valueOf(obj.optString("promptStyle"))
                    }.getOrDefault(LocalVlmPromptStyle.CHATML_GENERIC)
                    add(
                        LocalVlmSpec(
                            id = id,
                            displayName = name,
                            quantLabel = obj.optString("quantLabel", "Imported"),
                            modelFilename = modelFile,
                            modelUrl = "",
                            modelExpectedBytes = obj.optLong("modelExpectedBytes", 1_000_000L),
                            mmprojFilename = mmprojFile,
                            mmprojUrl = "",
                            mmprojExpectedBytes = obj.optLong("mmprojExpectedBytes", 1_000_000L),
                            recommendedContextSize = obj.optInt("recommendedContextSize", 3072),
                            recommendedMaxImageDimension = obj.optInt("recommendedMaxImageDimension", 512),
                            recommendedMaxTokens = obj.optInt("recommendedMaxTokens", 512),
                            promptStyle = style,
                            isCustom = true
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveCustomModel(context: Context, spec: LocalVlmSpec) {
        val existing = loadCustomModels(context).filterNot { it.id == spec.id } + spec.copy(isCustom = true)
        writeCustomModels(context, existing)
    }

    @Synchronized
    fun removeCustomModel(context: Context, modelId: String) {
        val updated = loadCustomModels(context).filterNot { it.id == modelId }
        writeCustomModels(context, updated)
    }

    private fun writeCustomModels(context: Context, models: List<LocalVlmSpec>) {
        val root = LocalAiModelManager.getRootDir(context)
        if (!root.exists()) root.mkdirs()
        val array = JSONArray()
        models.forEach { m ->
            array.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("displayName", m.displayName)
                    put("quantLabel", m.quantLabel)
                    put("modelFilename", m.modelFilename)
                    put("modelExpectedBytes", m.modelExpectedBytes)
                    put("mmprojFilename", m.mmprojFilename)
                    put("mmprojExpectedBytes", m.mmprojExpectedBytes)
                    put("recommendedContextSize", m.recommendedContextSize)
                    put("recommendedMaxImageDimension", m.recommendedMaxImageDimension)
                    put("recommendedMaxTokens", m.recommendedMaxTokens)
                    put("promptStyle", m.promptStyle.name)
                }
            )
        }
        // Write-then-rename so a crash / kill mid-write can never leave a truncated registry
        // (which would silently drop every imported model).
        val target = File(root, CUSTOM_REGISTRY_FILE)
        val tmp = File(root, "$CUSTOM_REGISTRY_FILE.tmp")
        tmp.writeText(array.toString())
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) {
                target.writeText(array.toString())
                tmp.delete()
            }
        }
    }

    private fun isSafePathSegment(value: String): Boolean =
        value != "." && value != ".." && value.none { it == '/' || it == '\\' || it == '\u0000' }
}
