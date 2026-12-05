package com.amresalehin.emregallery.ocr

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Manages bundled and on-demand ONNX models and character dictionaries for PP-OCRv5 Mobile.
 *
 * Lookup order for each model file:
 * 1. Already extracted/downloaded in private storage (`filesDir/ppocrv5/`).
 * 2. Bundled in APK assets (`assets/ppocrv5/`).
 * 3. On-demand HTTPS download from verified HuggingFace model repositories (official
 *    `PaddlePaddle` PP-OCRv5 mobile ONNX repos with `monkt/paddleocr-onnx` and mirror fallbacks),
 *    or a user-configured flat mirror URL if explicitly overridden.
 */
object PpOcrV5ModelManager {

    const val ASSET_DIR = "ppocrv5"
    const val STORAGE_DIR_NAME = "ppocrv5"
    const val DET_MODEL_FILE = "PP-OCRv5_mobile_det.onnx"
    const val CLS_MODEL_FILE = "ch_ppocr_mobile_v2.0_cls.onnx"

    private const val PREFS_NAME = "ppocrv5_model_prefs"
    private const val KEY_BASE_URL = "model_base_url"
    private const val LEGACY_BROKEN_BASE_URL =
        "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/models/ppocrv5"
    private const val DEFAULT_BASE_URL =
        "https://huggingface.co/monkt/paddleocr-onnx/resolve/main"
    private const val MIN_ONNX_BYTES = 1024L
    private const val MIN_DICT_BYTES = 16L

    internal data class PackDownloadSource(
        val recUrl: String,
        val dictUrl: String,
        val dictIsInferenceYml: Boolean
    )

    private val prepareLock = Any()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val defaultDetCandidateUrls = listOf(
        "https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_det_onnx/resolve/main/inference.onnx",
        "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/detection/v5/det.onnx"
    )

    private val defaultClsCandidateUrls = listOf(
        "https://huggingface.co/xberg-io/paddleocr-onnx-models/resolve/main/ch_ppocr_mobile_v2.0_cls_infer.onnx",
        "https://huggingface.co/SWHL/RapidOCR/resolve/main/PP-OCRv1/ch_ppocr_mobile_v2.0_cls_infer.onnx",
        "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/preprocessing/textline-orientation/PP-LCNet_x1_0_textline_ori.onnx"
    )

    private val defaultPackSources: Map<PpOcrV5ScriptPack, List<PackDownloadSource>> = mapOf(
        PpOcrV5ScriptPack.LATIN_CJK to listOf(
            PackDownloadSource(
                recUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_rec_onnx/resolve/main/inference.onnx",
                dictUrl = "https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_rec_onnx/resolve/main/inference.yml",
                dictIsInferenceYml = true
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/chinese/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/chinese/dict.txt",
                dictIsInferenceYml = false
            )
        ),
        PpOcrV5ScriptPack.DEVANAGARI to listOf(
            PackDownloadSource(
                recUrl = "https://huggingface.co/PaddlePaddle/devanagari_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.onnx",
                dictUrl = "https://huggingface.co/PaddlePaddle/devanagari_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.yml",
                dictIsInferenceYml = true
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/hindi/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/hindi/dict.txt",
                dictIsInferenceYml = false
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/deepghs/paddleocr/resolve/main/rec/devanagari_PP-OCRv3_rec/model.onnx",
                dictUrl = "https://huggingface.co/deepghs/paddleocr/resolve/main/rec/devanagari_PP-OCRv3_rec/dict.txt",
                dictIsInferenceYml = false
            )
        ),
        PpOcrV5ScriptPack.ARABIC to listOf(
            PackDownloadSource(
                recUrl = "https://huggingface.co/PaddlePaddle/arabic_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.onnx",
                dictUrl = "https://huggingface.co/PaddlePaddle/arabic_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.yml",
                dictIsInferenceYml = true
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/arabic/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/arabic/dict.txt",
                dictIsInferenceYml = false
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/deepghs/paddleocr/resolve/main/rec/arabic_PP-OCRv3_rec/model.onnx",
                dictUrl = "https://huggingface.co/deepghs/paddleocr/resolve/main/rec/arabic_PP-OCRv3_rec/dict.txt",
                dictIsInferenceYml = false
            )
        ),
        PpOcrV5ScriptPack.TAMIL to listOf(
            PackDownloadSource(
                recUrl = "https://huggingface.co/PaddlePaddle/ta_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.onnx",
                dictUrl = "https://huggingface.co/PaddlePaddle/ta_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.yml",
                dictIsInferenceYml = true
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/tamil/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/tamil/dict.txt",
                dictIsInferenceYml = false
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/deepghs/paddleocr/resolve/main/rec/ta_PP-OCRv3_rec/model.onnx",
                dictUrl = "https://huggingface.co/deepghs/paddleocr/resolve/main/rec/ta_PP-OCRv3_rec/dict.txt",
                dictIsInferenceYml = false
            )
        ),
        PpOcrV5ScriptPack.TELUGU to listOf(
            PackDownloadSource(
                recUrl = "https://huggingface.co/PaddlePaddle/te_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.onnx",
                dictUrl = "https://huggingface.co/PaddlePaddle/te_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.yml",
                dictIsInferenceYml = true
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/telugu/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/telugu/dict.txt",
                dictIsInferenceYml = false
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/deepghs/paddleocr/resolve/main/rec/te_PP-OCRv3_rec/model.onnx",
                dictUrl = "https://huggingface.co/deepghs/paddleocr/resolve/main/rec/te_PP-OCRv3_rec/dict.txt",
                dictIsInferenceYml = false
            )
        ),
        PpOcrV5ScriptPack.CYRILLIC to listOf(
            PackDownloadSource(
                recUrl = "https://huggingface.co/PaddlePaddle/eslav_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.onnx",
                dictUrl = "https://huggingface.co/PaddlePaddle/eslav_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.yml",
                dictIsInferenceYml = true
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/eslav/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/eslav/dict.txt",
                dictIsInferenceYml = false
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/eslav/eslav_PP-OCRv5_mobile_rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/eslav/ppocrv5_eslav_dict.txt",
                dictIsInferenceYml = false
            )
        ),
        PpOcrV5ScriptPack.KOREAN to listOf(
            PackDownloadSource(
                recUrl = "https://huggingface.co/PaddlePaddle/korean_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.onnx",
                dictUrl = "https://huggingface.co/PaddlePaddle/korean_PP-OCRv5_mobile_rec_onnx/resolve/main/inference.yml",
                dictIsInferenceYml = true
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/korean/rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/korean/dict.txt",
                dictIsInferenceYml = false
            ),
            PackDownloadSource(
                recUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/korean/korean_PP-OCRv5_mobile_rec.onnx",
                dictUrl = "https://huggingface.co/monkt/paddleocr-onnx/resolve/main/languages/korean/ppocrv5_korean_dict.txt",
                dictIsInferenceYml = false
            )
        )
    )

    fun getStorageDir(context: Context): File =
        File(context.applicationContext.filesDir, STORAGE_DIR_NAME)

    fun detModelFile(context: Context): File = File(getStorageDir(context), DET_MODEL_FILE)

    fun clsModelFile(context: Context): File = File(getStorageDir(context), CLS_MODEL_FILE)

    fun recModelFile(context: Context, pack: PpOcrV5ScriptPack): File =
        File(getStorageDir(context), pack.recModelFile)

    fun dictFile(context: Context, pack: PpOcrV5ScriptPack): File =
        File(getStorageDir(context), pack.dictFile)

    fun getModelBaseUrl(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_BASE_URL, null)
            ?.trim()
            ?.trimEnd('/')
            .orEmpty()
        if (stored.isBlank() || stored == LEGACY_BROKEN_BASE_URL) {
            return DEFAULT_BASE_URL
        }
        return stored
    }

    fun setModelBaseUrl(context: Context, url: String) {
        val cleaned = url.trim().trimEnd('/')
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (cleaned.isBlank() || cleaned == DEFAULT_BASE_URL || cleaned == LEGACY_BROKEN_BASE_URL) {
            prefs.edit().remove(KEY_BASE_URL).apply()
        } else {
            prefs.edit().putString(KEY_BASE_URL, cleaned).apply()
        }
    }

    internal fun resolveDetCandidateUrls(context: Context): List<String> {
        val baseUrl = getModelBaseUrl(context)
        return if (baseUrl != DEFAULT_BASE_URL) listOf("$baseUrl/$DET_MODEL_FILE") else defaultDetCandidateUrls
    }

    internal fun resolveClsCandidateUrls(context: Context): List<String> {
        val baseUrl = getModelBaseUrl(context)
        return if (baseUrl != DEFAULT_BASE_URL) listOf("$baseUrl/$CLS_MODEL_FILE") else defaultClsCandidateUrls
    }

    internal fun resolvePackCandidateSources(
        context: Context,
        pack: PpOcrV5ScriptPack
    ): List<PackDownloadSource> {
        val baseUrl = getModelBaseUrl(context)
        return if (baseUrl != DEFAULT_BASE_URL) {
            listOf(
                PackDownloadSource(
                    recUrl = "$baseUrl/${pack.recModelFile}",
                    dictUrl = "$baseUrl/${pack.dictFile}",
                    dictIsInferenceYml = false
                )
            )
        } else {
            defaultPackSources[pack].orEmpty()
        }
    }

    fun isFileBundledInAssets(context: Context, fileName: String): Boolean =
        runCatching {
            context.assets.open("$ASSET_DIR/$fileName").use { true }
        }.getOrDefault(false)

    fun isCoreInstalled(context: Context): Boolean {
        val det = detModelFile(context)
        return det.isFile && det.length() >= MIN_ONNX_BYTES
    }

    fun isClsInstalled(context: Context): Boolean {
        val cls = clsModelFile(context)
        return cls.isFile && cls.length() >= MIN_ONNX_BYTES
    }

    fun isPackBundledInAssets(context: Context, pack: PpOcrV5ScriptPack): Boolean =
        isFileBundledInAssets(context, pack.recModelFile) && isFileBundledInAssets(context, pack.dictFile)

    fun isPackInstalled(context: Context, pack: PpOcrV5ScriptPack): Boolean {
        val rec = recModelFile(context, pack)
        val dict = dictFile(context, pack)
        return rec.isFile && rec.length() >= MIN_ONNX_BYTES &&
            dict.isFile && dict.length() >= MIN_DICT_BYTES
    }

    fun isPackReady(context: Context, pack: PpOcrV5ScriptPack): Boolean =
        (isCoreInstalled(context) || isFileBundledInAssets(context, DET_MODEL_FILE)) &&
            (isPackInstalled(context, pack) || isPackBundledInAssets(context, pack))

    fun installedPackCodes(context: Context): Set<String> =
        PpOcrV5ScriptPack.entries
            .filter { isPackInstalled(context, it) }
            .mapTo(mutableSetOf()) { it.code }

    fun getPackStorageBytes(context: Context, pack: PpOcrV5ScriptPack): Long {
        val recBytes = recModelFile(context, pack).let { if (it.isFile) it.length() else 0L }
        val dictBytes = dictFile(context, pack).let { if (it.isFile) it.length() else 0L }
        return recBytes + dictBytes
    }

    fun getTotalStorageBytes(context: Context): Long {
        val dir = getStorageDir(context)
        return dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    /**
     * Ensures the shared detector (and optional orientation classifier) plus the requested
     * script pack(s) are extracted from assets or downloaded into private storage.
     */
    fun prepareCoreAndPacks(
        context: Context,
        packs: Collection<PpOcrV5ScriptPack>,
        onProgress: ((String) -> Unit)? = null
    ) {
        synchronized(prepareLock) {
            val dir = getStorageDir(context)
            if (!dir.exists() && !dir.mkdirs()) {
                error("Could not create PP-OCRv5 storage directory.")
            }
            if (!isCoreInstalled(context)) {
                onProgress?.invoke("Preparing PP-OCRv5 detector…")
                ensureSingleFile(
                    context = context,
                    fileName = DET_MODEL_FILE,
                    destination = detModelFile(context),
                    minBytes = MIN_ONNX_BYTES,
                    candidateUrls = resolveDetCandidateUrls(context)
                )
            }
            if (!isClsInstalled(context)) {
                runCatching {
                    onProgress?.invoke("Preparing orientation classifier…")
                    ensureSingleFile(
                        context = context,
                        fileName = CLS_MODEL_FILE,
                        destination = clsModelFile(context),
                        minBytes = MIN_ONNX_BYTES,
                        candidateUrls = resolveClsCandidateUrls(context)
                    )
                }
            }
            for (pack in packs.distinct()) {
                if (!isPackInstalled(context, pack)) {
                    onProgress?.invoke("Installing ${pack.title}…")
                    ensurePackFiles(context, pack)
                }
            }
        }
    }

    fun deletePack(context: Context, pack: PpOcrV5ScriptPack): Boolean {
        PpOcrV5Engine.invalidatePack(pack.code)
        val recDeleted = recModelFile(context, pack).let { !it.exists() || it.delete() }
        val dictDeleted = dictFile(context, pack).let { !it.exists() || it.delete() }
        return recDeleted && dictDeleted
    }

    fun deleteAllModels(context: Context): Boolean {
        PpOcrV5Engine.close()
        return getStorageDir(context).deleteRecursively()
    }

    private fun ensureSingleFile(
        context: Context,
        fileName: String,
        destination: File,
        minBytes: Long,
        candidateUrls: List<String>
    ) {
        if (destination.isFile && destination.length() >= minBytes) return
        val parent = destination.parentFile ?: error("Invalid destination directory for $fileName")
        if (!parent.exists() && !parent.mkdirs()) {
            error("Could not create directory for $fileName")
        }
        val temporary = File(parent, "$fileName.tmp_${System.nanoTime()}")
        try {
            if (!copyAssetToFile(context, fileName, temporary, minBytes)) {
                downloadFirstAvailable(
                    urls = candidateUrls,
                    destination = temporary,
                    minBytes = minBytes,
                    expectOnnxBinary = fileName.endsWith(".onnx", ignoreCase = true),
                    assetLabel = fileName
                )
            }
            commitTemporaryFile(temporary, destination, minBytes, fileName)
        } catch (e: Exception) {
            temporary.delete()
            throw IllegalStateException("PP-OCRv5 asset '$fileName' could not be installed: ${e.message}", e)
        }
    }

    private fun ensurePackFiles(context: Context, pack: PpOcrV5ScriptPack) {
        val recDest = recModelFile(context, pack)
        val dictDest = dictFile(context, pack)
        if (isPackInstalled(context, pack)) return

        val parent = recDest.parentFile ?: error("Invalid destination directory for ${pack.title}")
        if (!parent.exists() && !parent.mkdirs()) {
            error("Could not create directory for ${pack.title}")
        }

        val recTemp = File(parent, "${pack.recModelFile}.tmp_${System.nanoTime()}")
        val dictTemp = File(parent, "${pack.dictFile}.tmp_${System.nanoTime()}")
        try {
            val bundledBoth = copyAssetToFile(context, pack.recModelFile, recTemp, MIN_ONNX_BYTES) &&
                copyAssetToFile(context, pack.dictFile, dictTemp, MIN_DICT_BYTES)
            if (!bundledBoth) {
                recTemp.delete()
                dictTemp.delete()
                val sources = resolvePackCandidateSources(context, pack)
                if (sources.isEmpty()) error("No download repository configured for ${pack.title}.")
                var lastError: Throwable? = null
                var installed = false
                for (source in sources) {
                    recTemp.delete()
                    dictTemp.delete()
                    val result = runCatching {
                        downloadPackSource(source, parent, pack.dictFile, recTemp, dictTemp)
                    }
                    if (result.isSuccess && recTemp.length() >= MIN_ONNX_BYTES && dictTemp.length() >= MIN_DICT_BYTES) {
                        installed = true
                        break
                    } else {
                        lastError = result.exceptionOrNull()
                    }
                }
                if (!installed) {
                    throw (lastError ?: IllegalStateException("All download sources failed for ${pack.title}."))
                }
            }
            commitTemporaryFile(recTemp, recDest, MIN_ONNX_BYTES, pack.recModelFile)
            commitTemporaryFile(dictTemp, dictDest, MIN_DICT_BYTES, pack.dictFile)
        } catch (e: Exception) {
            recTemp.delete()
            dictTemp.delete()
            throw IllegalStateException("PP-OCRv5 asset '${pack.recModelFile}' could not be installed: ${e.message}", e)
        }
    }

    private fun downloadPackSource(
        source: PackDownloadSource,
        parent: File,
        dictFileName: String,
        recTemp: File,
        dictTemp: File
    ) {
        downloadUrlToFile(source.recUrl, recTemp, MIN_ONNX_BYTES, expectOnnxBinary = true)
        if (source.dictIsInferenceYml) {
            val ymlTemp = File(parent, "$dictFileName.yml.tmp_${System.nanoTime()}")
            try {
                downloadUrlToFile(source.dictUrl, ymlTemp, MIN_DICT_BYTES, expectOnnxBinary = false)
                val characters = extractDictionaryFromInferenceYaml(ymlTemp.readText(Charsets.UTF_8))
                if (characters.isEmpty()) {
                    error("No character_dict entries found in ${source.dictUrl}")
                }
                dictTemp.writeText(characters.joinToString(separator = "\n", postfix = "\n"), Charsets.UTF_8)
            } finally {
                ymlTemp.delete()
            }
        } else {
            downloadUrlToFile(source.dictUrl, dictTemp, MIN_DICT_BYTES, expectOnnxBinary = false)
        }
    }

    private fun copyAssetToFile(context: Context, fileName: String, destination: File, minBytes: Long): Boolean =
        try {
            context.assets.open("$ASSET_DIR/$fileName").use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
            destination.length() >= minBytes
        } catch (_: Exception) {
            destination.delete()
            false
        }

    private fun downloadFirstAvailable(
        urls: List<String>,
        destination: File,
        minBytes: Long,
        expectOnnxBinary: Boolean,
        assetLabel: String
    ) {
        if (urls.isEmpty()) error("No download URLs configured for $assetLabel.")
        var lastError: Throwable? = null
        for (url in urls) {
            destination.delete()
            val result = runCatching { downloadUrlToFile(url, destination, minBytes, expectOnnxBinary) }
            if (result.isSuccess && destination.length() >= minBytes) return
            lastError = result.exceptionOrNull()
        }
        throw (lastError ?: IllegalStateException("Could not download $assetLabel."))
    }

    private fun downloadUrlToFile(urlString: String, destination: File, minBytes: Long, expectOnnxBinary: Boolean) {
        val request = Request.Builder()
            .url(urlString)
            .header("User-Agent", "EmreGallery-Android/1.0")
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code} while fetching $urlString")
            val contentType = response.header("Content-Type").orEmpty().lowercase()
            if ("text/html" in contentType) {
                error("Unexpected HTML response ($contentType) while fetching $urlString")
            }
            val body = response.body ?: error("Empty response body while fetching $urlString")
            body.byteStream().use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
        }
        if (destination.length() < minBytes) {
            error("Downloaded asset from $urlString is incomplete (${destination.length()} bytes).")
        }
        if (expectOnnxBinary) {
            val head = destination.inputStream().use { input ->
                val buf = ByteArray(64)
                val read = input.read(buf)
                if (read > 0) String(buf, 0, read, Charsets.UTF_8).trimStart() else ""
            }
            if (head.startsWith("<!DOCTYPE", ignoreCase = true) || head.startsWith("<html", ignoreCase = true)) {
                error("Received HTML error page instead of ONNX binary from $urlString")
            }
        }
    }

    private fun commitTemporaryFile(temporary: File, destination: File, minBytes: Long, fileName: String) {
        if (temporary.length() < minBytes) {
            error("Downloaded PP-OCRv5 asset '$fileName' is incomplete (${temporary.length()} bytes).")
        }
        if (destination.exists()) destination.delete()
        if (!temporary.renameTo(destination)) {
            temporary.copyTo(destination, overwrite = true)
            temporary.delete()
        }
    }

    /**
     * Extracts `PostProcess.character_dict` (and optional `use_space_char`) from PaddlePaddle's
     * official `inference.yml` config so it can be loaded cleanly as a line-delimited `dict.txt`.
     */
    internal fun extractDictionaryFromInferenceYaml(yamlText: String): List<String> {
        val lines = yamlText.lines()
        val dictKeyRegex = Regex("""^(\s*)character_dict\s*:\s*$""")
        val useSpaceRegex = Regex("""^\s*use_space_char\s*:\s*(true|false)\s*(?:#.*)?$""", RegexOption.IGNORE_CASE)

        var useSpaceChar = false
        for (line in lines) {
            val match = useSpaceRegex.matchEntire(line)
            if (match != null) {
                useSpaceChar = match.groupValues[1].equals("true", ignoreCase = true)
            }
        }

        val startIndex = lines.indexOfFirst { dictKeyRegex.matches(it) }
        if (startIndex == -1) return emptyList()

        val keyIndent = dictKeyRegex.matchEntire(lines[startIndex])!!.groupValues[1].length
        val chars = ArrayList<String>(256)

        for (i in (startIndex + 1) until lines.size) {
            val line = lines[i]
            if (line.isBlank()) continue
            val trimmedStart = line.trimStart()
            if (trimmedStart.startsWith("#")) continue

            val indent = line.length - trimmedStart.length
            if (!trimmedStart.startsWith("-") || indent < keyIndent) break

            val rawItem = trimmedStart.substring(1).trimStart()
            val parsed = parseYamlScalar(rawItem)
            if (parsed.isNotEmpty()) chars.add(parsed)
        }

        if (useSpaceChar && !chars.contains(" ")) chars.add(" ")
        return chars
    }

    private fun parseYamlScalar(raw: String): String {
        if (raw.isEmpty()) return ""
        return when (raw.first()) {
            '\'' -> {
                val closing = findSingleQuotedEnd(raw)
                if (closing > 0) raw.substring(1, closing).replace("''", "'") else raw
            }
            '"' -> {
                val closing = findDoubleQuotedEnd(raw)
                if (closing > 0) unescapeYamlDoubleQuoted(raw.substring(1, closing)) else raw
            }
            else -> raw.trimEnd()
        }
    }

    private fun findSingleQuotedEnd(raw: String): Int {
        var i = 1
        while (i < raw.length) {
            if (raw[i] == '\'') {
                if (i + 1 < raw.length && raw[i + 1] == '\'') i += 2 else return i
            } else {
                i++
            }
        }
        return -1
    }

    private fun findDoubleQuotedEnd(raw: String): Int {
        var i = 1
        var escaped = false
        while (i < raw.length) {
            val ch = raw[i]
            if (escaped) {
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '"') {
                return i
            }
            i++
        }
        return -1
    }

    private fun unescapeYamlDoubleQuoted(inner: String): String {
        val sb = StringBuilder(inner.length)
        var i = 0
        while (i < inner.length) {
            val ch = inner[i]
            if (ch == '\\' && i + 1 < inner.length) {
                val next = inner[i + 1]
                when (next) {
                    '\\' -> { sb.append('\\'); i += 2 }
                    '"' -> { sb.append('"'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '0' -> { sb.append('\u0000'); i += 2 }
                    'x' -> {
                        val code = if (i + 4 <= inner.length) inner.substring(i + 2, i + 4).toIntOrNull(16) else null
                        if (code != null) { sb.append(code.toChar()); i += 4 } else { sb.append("\\x"); i += 2 }
                    }
                    'u' -> {
                        val code = if (i + 6 <= inner.length) inner.substring(i + 2, i + 6).toIntOrNull(16) else null
                        if (code != null) { sb.append(code.toChar()); i += 6 } else { sb.append("\\u"); i += 2 }
                    }
                    'U' -> {
                        val code = if (i + 10 <= inner.length) inner.substring(i + 2, i + 10).toIntOrNull(16) else null
                        if (code != null) { sb.appendCodePoint(code); i += 10 } else { sb.append("\\U"); i += 2 }
                    }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }
}
