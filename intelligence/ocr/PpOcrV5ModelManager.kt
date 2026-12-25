package com.amresalehin.emregallery.intelligence.ocr

import android.content.Context
import com.amresalehin.emregallery.AppNotifications
import com.amresalehin.emregallery.core.storage.ModelDownloadHttpClient
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Manages bundled and on-demand ONNX models and character dictionaries for PP-OCRv5 Mobile.
 *
 * Lookup order for each model file:
 * 1. Already extracted/downloaded in private storage (`filesDir/ppocrv5/`).
 * 2. Bundled in APK assets (`assets/ppocrv5/`).
 * 3. On-demand HTTPS download from the official PaddlePaddle PP-OCRv5 mobile ONNX repositories,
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
        ModelDownloadHttpClient.createClient(connectTimeoutSec = 20L, readTimeoutSec = 120L)
    }

    private val defaultDetCandidateUrls = listOf(
        "https://huggingface.co/PaddlePaddle/PP-OCRv5_mobile_det_onnx/resolve/main/inference.onnx"
    )

    private val defaultClsCandidateUrls = listOf(
        "https://huggingface.co/PaddlePaddle/PP-LCNet_x1_0_textline_ori_onnx/resolve/main/inference.onnx",
        "https://huggingface.co/xberg-io/paddleocr-onnx-models/resolve/main/ch_ppocr_mobile_v2.0_cls_infer.onnx"
    )

    private fun officialPackSource(family: PpOcrV5ModelFamily): PackDownloadSource =
        PackDownloadSource(
            recUrl = "https://huggingface.co/PaddlePaddle/${family.repository}/resolve/main/inference.onnx",
            dictUrl = "https://huggingface.co/PaddlePaddle/${family.repository}/resolve/main/inference.yml",
            dictIsInferenceYml = true
        )

    fun getStorageDir(context: Context): File =
        File(context.applicationContext.filesDir, STORAGE_DIR_NAME)

    fun detModelFile(context: Context): File = File(getStorageDir(context), DET_MODEL_FILE)

    fun clsModelFile(context: Context): File = File(getStorageDir(context), CLS_MODEL_FILE)

    fun recModelFile(context: Context, pack: PpOcrV5ScriptPack): File =
        File(getStorageDir(context), pack.modelFamily.recModelFile)

    fun dictFile(context: Context, pack: PpOcrV5ScriptPack): File =
        File(getStorageDir(context), pack.modelFamily.dictFile)

    fun recModelFile(context: Context, family: PpOcrV5ModelFamily): File =
        File(getStorageDir(context), family.recModelFile)

    fun dictFile(context: Context, family: PpOcrV5ModelFamily): File =
        File(getStorageDir(context), family.dictFile)

    fun isFamilyInstalled(context: Context, family: PpOcrV5ModelFamily): Boolean {
        val rec = recModelFile(context, family)
        val dict = dictFile(context, family)
        return rec.isFile && rec.length() >= MIN_ONNX_BYTES &&
            dict.isFile && dict.length() >= MIN_DICT_BYTES
    }

    fun isFamilyReady(context: Context, family: PpOcrV5ModelFamily): Boolean =
        (isCoreInstalled(context) || isFileBundledInAssets(context, DET_MODEL_FILE)) &&
            (isFamilyInstalled(context, family) ||
                (isFileBundledInAssets(context, family.recModelFile) &&
                    isFileBundledInAssets(context, family.dictFile)))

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

    internal fun resolveFamilyCandidateSources(
        context: Context,
        family: PpOcrV5ModelFamily
    ): List<PackDownloadSource> {
        val baseUrl = getModelBaseUrl(context)
        return if (baseUrl != DEFAULT_BASE_URL) {
            listOf(
                PackDownloadSource(
                    recUrl = "$baseUrl/${family.recModelFile}",
                    dictUrl = "$baseUrl/${family.dictFile}",
                    dictIsInferenceYml = false
                )
            )
        } else {
            listOf(officialPackSource(family))
        }
    }

    internal fun resolvePackCandidateSources(
        context: Context,
        pack: PpOcrV5ScriptPack
    ): List<PackDownloadSource> = resolveFamilyCandidateSources(context, pack.modelFamily)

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
        isFileBundledInAssets(context, pack.modelFamily.recModelFile) &&
            isFileBundledInAssets(context, pack.modelFamily.dictFile)

    fun isPackInstalled(context: Context, pack: PpOcrV5ScriptPack): Boolean =
        isFamilyInstalled(context, pack.modelFamily)

    fun isPackReady(context: Context, pack: PpOcrV5ScriptPack): Boolean =
        isFamilyReady(context, pack.modelFamily)

    /** Returns installed model-family IDs, not language IDs. */
    fun installedPackCodes(context: Context): Set<String> =
        PpOcrV5ModelFamily.entries
            .filter { isFamilyInstalled(context, it) }
            .mapTo(mutableSetOf()) { it.code }

    fun getPackStorageBytes(context: Context, pack: PpOcrV5ScriptPack): Long {
        val rec = recModelFile(context, pack.modelFamily)
        val dict = dictFile(context, pack.modelFamily)
        return (if (rec.isFile) rec.length() else 0L) +
            (if (dict.isFile) dict.length() else 0L)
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
            val appCtx = context.applicationContext
            val dir = getStorageDir(appCtx)
            if (!dir.exists() && !dir.mkdirs()) {
                error("Could not create PP-OCRv5 storage directory.")
            }
            val missingCore = !isCoreInstalled(appCtx)
            val missingCls = !isClsInstalled(appCtx)
            val distinctFamilies = packs.map { it.modelFamily }.distinct()
            val missingFamilies = distinctFamilies.filterNot { isFamilyInstalled(appCtx, it) }
            val totalSteps = (if (missingCore) 1 else 0) + (if (missingCls) 1 else 0) + missingFamilies.size
            val notifId = AppNotifications.modelDownloadNotificationId("ppocrv5")
            val openIntent = AppNotifications.createOpenOcrSettingsPendingIntent(appCtx)
            var completedSteps = 0

            fun notifyStep(detail: String) {
                if (totalSteps <= 0) return
                val pct = ((completedSteps * 100) / totalSteps).coerceIn(0, 99)
                AppNotifications.showTaskProgressNotification(
                    context = appCtx,
                    channelId = AppNotifications.CHANNEL_DOWNLOADS,
                    notificationId = notifId,
                    title = "PP-OCRv5",
                    detailText = detail,
                    progressPercent = pct,
                    contentIntent = openIntent
                )
            }

            try {
                if (missingCore) {
                    onProgress?.invoke("Preparing PP-OCRv5 detector…")
                    notifyStep("Downloading detector…")
                    ensureSingleFile(
                        context = appCtx,
                        fileName = DET_MODEL_FILE,
                        destination = detModelFile(appCtx),
                        minBytes = MIN_ONNX_BYTES,
                        candidateUrls = resolveDetCandidateUrls(appCtx)
                    )
                    completedSteps++
                }
                if (missingCls) {
                    runCatching {
                        onProgress?.invoke("Preparing orientation classifier…")
                        notifyStep("Downloading classifier…")
                        ensureSingleFile(
                            context = appCtx,
                            fileName = CLS_MODEL_FILE,
                            destination = clsModelFile(appCtx),
                            minBytes = MIN_ONNX_BYTES,
                            candidateUrls = resolveClsCandidateUrls(appCtx)
                        )
                    }.onFailure { err ->
                        if (err is kotlinx.coroutines.CancellationException) throw err
                        runCatching { android.util.Log.w("PpOcrV5ModelManager", "Optional CLS model download failed: ${err.message}", err) }
                    }
                    completedSteps++
                }
                var installedAny = false
                for (family in missingFamilies) {
                    if (!isFamilyInstalled(appCtx, family)) {
                        onProgress?.invoke("Installing ${family.modelName}…")
                        notifyStep("Downloading ${family.modelName}…")
                        ensureFamilyFiles(appCtx, family)
                        installedAny = true
                    }
                    completedSteps++
                }
                if (installedAny) {
                    OcrSyncEvents.notifyModelInventoryChanged()
                }
                if (totalSteps > 0) {
                    AppNotifications.showTaskResultNotification(
                        context = appCtx,
                        channelId = AppNotifications.CHANNEL_DOWNLOADS,
                        notificationId = notifId,
                        title = "PP-OCRv5",
                        detailText = "Models ready",
                        contentIntent = openIntent
                    )
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                if (totalSteps > 0) AppNotifications.safeCancel(appCtx, notifId)
                throw ce
            } catch (t: Throwable) {
                if (totalSteps > 0) {
                    AppNotifications.showTaskResultNotification(
                        context = appCtx,
                        channelId = AppNotifications.CHANNEL_DOWNLOADS,
                        notificationId = notifId,
                        title = "PP-OCRv5",
                        detailText = "Download failed",
                        contentIntent = openIntent
                    )
                }
                throw t
            }
        }
    }

    fun deletePack(context: Context, pack: PpOcrV5ScriptPack): Boolean =
        deleteFamily(context, pack.modelFamily)

    fun deleteFamily(context: Context, family: PpOcrV5ModelFamily): Boolean {
        PpOcrV5Engine.invalidatePack(family.code)
        val recDeleted = recModelFile(context, family).let { !it.exists() || it.delete() }
        val dictDeleted = dictFile(context, family).let { !it.exists() || it.delete() }
        OcrSyncEvents.notifyModelInventoryChanged()
        return recDeleted && dictDeleted
    }

    fun deleteAllModels(context: Context): Boolean {
        PpOcrV5Engine.close()
        return getStorageDir(context).deleteRecursively().also {
            OcrSyncEvents.notifyModelInventoryChanged()
        }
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
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw IllegalStateException("PP-OCRv5 asset '$fileName' could not be installed: ${e.message}", e)
        }
    }

    private fun ensureFamilyFiles(context: Context, family: PpOcrV5ModelFamily) {
        val recDest = recModelFile(context, family)
        val dictDest = dictFile(context, family)
        if (isFamilyInstalled(context, family)) return

        val parent = recDest.parentFile ?: error("Invalid destination directory for ${family.modelName}")
        if (!parent.exists() && !parent.mkdirs()) {
            error("Could not create directory for ${family.modelName}")
        }

        val recTemp = File(parent, "${family.recModelFile}.tmp_${System.nanoTime()}")
        val dictTemp = File(parent, "${family.dictFile}.tmp_${System.nanoTime()}")
        try {
            val bundledBoth = copyAssetToFile(context, family.recModelFile, recTemp, MIN_ONNX_BYTES) &&
                copyAssetToFile(context, family.dictFile, dictTemp, MIN_DICT_BYTES)
            if (!bundledBoth) {
                recTemp.delete()
                dictTemp.delete()
                val sources = resolveFamilyCandidateSources(context, family)
                if (sources.isEmpty()) error("No download repository configured for ${family.modelName}.")
                var lastError: Throwable? = null
                var installed = false
                for (source in sources) {
                    recTemp.delete()
                    dictTemp.delete()
                    val result = runCatching {
                        downloadPackSource(source, parent, family.dictFile, recTemp, dictTemp)
                    }
                    if (result.isSuccess && recTemp.length() >= MIN_ONNX_BYTES && dictTemp.length() >= MIN_DICT_BYTES) {
                        installed = true
                        break
                    } else {
                        val err = result.exceptionOrNull()
                        if (err is kotlinx.coroutines.CancellationException) throw err
                        lastError = err
                    }
                }
                if (!installed) {
                    throw (lastError ?: IllegalStateException("All download sources failed for ${family.modelName}."))
                }
            }
            commitTemporaryFile(recTemp, recDest, MIN_ONNX_BYTES, family.recModelFile)
            commitTemporaryFile(dictTemp, dictDest, MIN_DICT_BYTES, family.dictFile)
        } catch (e: Exception) {
            recTemp.delete()
            dictTemp.delete()
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw IllegalStateException("PP-OCRv5 asset '${family.recModelFile}' could not be installed: ${e.message}", e)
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
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            runCatching { android.util.Log.w("PpOcrV5ModelManager", "Suppressed exception: ${e.message}", e) }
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
            val err = result.exceptionOrNull()
            if (err is kotlinx.coroutines.CancellationException) throw err
            lastError = err
        }
        throw (lastError ?: IllegalStateException("Could not download $assetLabel."))
    }

    private fun downloadUrlToFile(urlString: String, destination: File, minBytes: Long, expectOnnxBinary: Boolean) {
        val candidates = ModelDownloadHttpClient.expandWithMirrorFallbacks(urlString)
        var lastError: Throwable? = null
        for (candidateUrl in candidates) {
            destination.delete()
            val attempt = runCatching {
                downloadSingleUrlToFile(candidateUrl, destination, minBytes, expectOnnxBinary)
            }
            if (attempt.isSuccess) return
            val err = attempt.exceptionOrNull()
            if (err is kotlinx.coroutines.CancellationException) throw err
            lastError = err
        }
        throw (lastError ?: IllegalStateException("Could not download $urlString"))
    }

    private fun downloadSingleUrlToFile(urlString: String, destination: File, minBytes: Long, expectOnnxBinary: Boolean) {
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
            val expectedLength = body.contentLength()
            body.byteStream().use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
            if (expectedLength > 0L && destination.length() != expectedLength) {
                error("Incomplete download from $urlString (${destination.length()} / $expectedLength bytes).")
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

        var hasPostProcessSection = false
        var postProcessIndent = -1
        var inPostProcess = false
        var postProcessUseSpace: Boolean? = null
        var globalUseSpace = false
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val indent = line.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            if (trimmed == "PostProcess:" || trimmed.startsWith("PostProcess:")) {
                hasPostProcessSection = true
                inPostProcess = true
                postProcessIndent = indent
                continue
            }
            if (inPostProcess && indent <= postProcessIndent) {
                inPostProcess = false
            }
            val match = useSpaceRegex.matchEntire(line)
            if (match != null) {
                val enabled = match.groupValues[1].equals("true", ignoreCase = true)
                if (inPostProcess) {
                    postProcessUseSpace = enabled
                } else {
                    globalUseSpace = enabled
                }
            }
        }
        val useSpaceChar = if (hasPostProcessSection) {
            postProcessUseSpace ?: false
        } else {
            globalUseSpace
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
