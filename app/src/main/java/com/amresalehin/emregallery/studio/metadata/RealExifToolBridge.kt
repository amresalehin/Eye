package com.amresalehin.emregallery.studio.metadata

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import com.amresalehin.emregallery.core.media.ExifMetadataCache
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.gallery.map.PhotoMapLocationCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * In-process JNI bridge to Phil Harvey's real Perl `Image::ExifTool` (`libperl_exiftool.so`).
 *
 * - Runs `libperl.a` directly inside the app process via `System.loadLibrary("perl_exiftool")`
 *   (100% compatible with `useLegacyPackaging = false`, 16 KB page sizes, and Android 10–16 W^X).
 * - Unpacks `assets/exiftool_bundle.zip` once into `filesDir/exiftool_runtime/`.
 * - Falls back gracefully (`isAvailable() == false`) in Robolectric tests or local builds where
 *   `libperl_exiftool.so` has not been compiled yet.
 */
object RealExifToolBridge {

    private const val BUNDLE_ASSET = "exiftool_bundle.zip"
    private const val RUNTIME_DIR_NAME = "exiftool_runtime"
    private const val MARKER_FILE = ".bundle_v1"

    private val bridgeMutex = Mutex()

    @Volatile
    private var nativeLoadAttempted = false

    @Volatile
    private var nativeLoaded = false

    @Volatile
    private var cachedVersion: String? = null

    @JvmStatic
    private external fun nativeRunExifTool(
        runtimeDir: String,
        argFilePath: String,
        outFilePath: String,
        errFilePath: String
    ): Int

    fun isNativeLibraryLoaded(): Boolean {
        if (!nativeLoadAttempted) {
            synchronized(this) {
                if (!nativeLoadAttempted) {
                    nativeLoaded = runCatching {
                        System.loadLibrary("perl_exiftool")
                        true
                    }.getOrDefault(false)
                    nativeLoadAttempted = true
                }
            }
        }
        return nativeLoaded
    }

    fun isAvailable(context: Context): Boolean {
        if (!isNativeLibraryLoaded()) return false
        val runtime = File(context.filesDir, RUNTIME_DIR_NAME)
        if (File(runtime, "exiftool").isFile) return true
        return runCatching {
            context.assets.list("")?.contains(BUNDLE_ASSET) == true
        }.getOrDefault(false)
    }

    data class ExecutionResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String
    ) {
        val isSuccess: Boolean get() = exitCode == 0
    }

    private fun ensureRuntimeExtracted(context: Context): File? {
        val runtimeDir = File(context.filesDir, RUNTIME_DIR_NAME)
        val marker = File(runtimeDir, MARKER_FILE)
        val exiftoolFile = File(runtimeDir, "exiftool")
        if (marker.isFile && exiftoolFile.isFile) {
            File(runtimeDir, "tmp").mkdirs()
            return runtimeDir
        }
        return runCatching {
            if (runtimeDir.exists()) runtimeDir.deleteRecursively()
            runtimeDir.mkdirs()
            File(runtimeDir, "tmp").mkdirs()
            context.assets.open(BUNDLE_ASSET).use { raw ->
                ZipInputStream(raw.buffered()).use { zis ->
                    var entry = zis.nextEntry
                    val canonicalRoot = runtimeDir.canonicalPath + File.separator
                    while (entry != null) {
                        val out = File(runtimeDir, entry.name)
                        val canonicalOut = out.canonicalPath
                        if (!canonicalOut.startsWith(canonicalRoot)) {
                            throw SecurityException("Invalid zip entry: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { fos -> zis.copyTo(fos) }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            marker.writeText("ok", Charsets.UTF_8)
            runtimeDir
        }.getOrNull()
    }

    suspend fun getVersion(context: Context): String? {
        cachedVersion?.let { return it }
        if (!isAvailable(context)) return null
        val res = runRawArgs(context, listOf("-ver"))
        val ver = res.stdout.trim().takeIf { res.isSuccess && it.isNotEmpty() } ?: return null
        cachedVersion = ver
        return ver
    }

    /**
     * Runs Phil Harvey's `exiftool` with exact argument lines written to an `-@` argfile.
     */
    suspend fun runRawArgs(context: Context, args: List<String>): ExecutionResult = withContext(Dispatchers.IO) {
        if (!isNativeLibraryLoaded()) {
            return@withContext ExecutionResult(-1, "", "libperl_exiftool.so not loaded")
        }
        bridgeMutex.withLock {
            val runtimeDir = ensureRuntimeExtracted(context)
                ?: return@withLock ExecutionResult(-2, "", "Failed to extract exiftool_bundle.zip")

            val workDir = File(context.cacheDir, "exiftool_io").apply { mkdirs() }
            val stamp = System.nanoTime()
            val argFile = File(workDir, "args_$stamp.txt")
            val outFile = File(workDir, "out_$stamp.txt")
            val errFile = File(workDir, "err_$stamp.txt")
            try {
                // ExifTool -@ argfile reads one argument per line (UTF-8)
                argFile.writeText(args.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
                val code = nativeRunExifTool(
                    runtimeDir = runtimeDir.absolutePath,
                    argFilePath = argFile.absolutePath,
                    outFilePath = outFile.absolutePath,
                    errFilePath = errFile.absolutePath
                )
                val stdout = if (outFile.isFile) outFile.readText(Charsets.UTF_8) else ""
                val stderr = if (errFile.isFile) errFile.readText(Charsets.UTF_8) else ""
                ExecutionResult(code, stdout, stderr)
            } finally {
                runCatching { argFile.delete() }
                runCatching { outFile.delete() }
                runCatching { errFile.delete() }
            }
        }
    }

    /**
     * Reads all metadata tags from [item] using `exiftool -j -G1 -a -u -s`.
     */
    suspend fun inspectTags(context: Context, item: MediaItem): List<MetadataTagEntry>? = withContext(Dispatchers.IO) {
        if (!isAvailable(context)) return@withContext null
        val direct = resolveDirectFile(item)?.takeIf { it.isFile && it.canRead() }
        var tempStage: File? = null
        val targetFile = direct ?: run {
            val stageDir = File(context.cacheDir, "exiftool_stage").apply { mkdirs() }
            val ext = item.name.substringAfterLast('.', "bin")
            val tmp = File(stageDir, "read_${System.nanoTime()}.$ext")
            val copied = runCatching {
                context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output) }
                } != null
            }.getOrDefault(false)
            if (!copied) {
                runCatching { tmp.delete() }
                return@withContext null
            }
            tempStage = tmp
            tmp
        }

        try {
            val res = runRawArgs(context, listOf("-j", "-G1", "-a", "-u", "-s", targetFile.absolutePath))
            if (!res.isSuccess || res.stdout.isBlank()) return@withContext null
            parseExifToolJsonTags(res.stdout)
        } finally {
            tempStage?.let { runCatching { it.delete() } }
        }
    }

    /**
     * Parses `exiftool -j -G1` JSON output into [MetadataTagEntry] items.
     */
    internal fun parseExifToolJsonTags(jsonText: String): List<MetadataTagEntry> {
        val list = ArrayList<MetadataTagEntry>()
        runCatching {
            val arr = JSONArray(jsonText.trim())
            if (arr.length() == 0) return emptyList()
            val obj = arr.getJSONObject(0)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val fullKey = keys.next()
                if (fullKey == "SourceFile") continue
                val rawVal = when (val v = obj.opt(fullKey)) {
                    null, JSONObject.NULL -> ""
                    is JSONArray -> (0 until v.length()).joinToString(", ") { v.optString(it) }
                    else -> v.toString()
                }
                if (rawVal.isBlank()) continue
                val group = fullKey.substringBefore(':', "")
                val tag = fullKey.substringAfter(':', fullKey)
                val ns = mapGroupToNamespace(group)
                val src = mapGroupToSource(group)
                list.add(
                    MetadataTagEntry(
                        namespace = ns,
                        key = tag,
                        displayName = if (group.isNotBlank()) "$group:$tag" else tag,
                        rawValue = rawVal,
                        formattedValue = rawVal,
                        source = src,
                        editable = ns != MetadataNamespace.FILE && ns != MetadataNamespace.C2PA
                    )
                )
            }
        }
        return list
    }

    private fun mapGroupToNamespace(group: String): MetadataNamespace {
        val g = group.lowercase(Locale.ROOT)
        return when {
            g == "system" || g == "file" -> MetadataNamespace.FILE
            g == "gps" -> MetadataNamespace.GPS
            g.startsWith("xmp") -> MetadataNamespace.XMP
            g == "iptc" -> MetadataNamespace.IPTC
            g.contains("jumbf") || g.contains("c2pa") -> MetadataNamespace.C2PA
            g == "makernotes" || g in setOf("canon", "nikon", "sony", "fujifilm", "olympus", "panasonic", "pentax", "apple", "samsung", "google") ->
                MetadataNamespace.MAKER_NOTES
            g == "quicktime" || g == "matroska" || g.startsWith("track") || g == "riff" ->
                MetadataNamespace.VIDEO
            g == "composite" -> MetadataNamespace.PROVENANCE
            else -> MetadataNamespace.EXIF
        }
    }

    private fun mapGroupToSource(group: String): MetadataSource {
        val g = group.lowercase(Locale.ROOT)
        return when {
            g.startsWith("xmp") -> MetadataSource.EMBEDDED_XMP
            g == "iptc" -> MetadataSource.IPTC_IIM
            g == "quicktime" || g == "matroska" -> MetadataSource.CONTAINER_ATOM
            g == "system" || g == "file" -> MetadataSource.FILE_MTIME
            else -> MetadataSource.EXIF_ORIGINAL
        }
    }

    /**
     * Executes arbitrary ExifTool CLI arguments across [items].
     * Handles both direct-path writes (with All Files Access) and Scoped Storage temp-file staging.
     */
    suspend fun executeCliOnItems(
        context: Context,
        items: List<MediaItem>,
        cliArgs: List<String>,
        addOverwriteOriginal: Boolean = true,
        onProgress: ((Int, Int) -> Unit)? = null
    ): ExecutionResult = withContext(Dispatchers.IO) {
        if (!isAvailable(context)) {
            return@withContext ExecutionResult(-1, "", "Real ExifTool runtime unavailable")
        }
        if (items.isEmpty()) {
            return@withContext ExecutionResult(0, "", "")
        }

        val normalizedArgs = cliArgs.toMutableList()
        val hasReadOnlyFlag = normalizedArgs.any {
            it == "-j" || it == "-json" || it == "-csv" || it == "-ver" || it == "-list" || it == "-listw"
        }
        if (addOverwriteOriginal && !hasReadOnlyFlag &&
            normalizedArgs.none { it.startsWith("-overwrite_original") || it == "-o" }
        ) {
            normalizedArgs.add(0, "-overwrite_original")
        }

        val directPaths = ArrayList<String>()
        val stagedItems = ArrayList<Pair<MediaItem, File>>()
        val stageDir = File(context.cacheDir, "exiftool_stage").apply { mkdirs() }

        for (item in items) {
            val direct = resolveDirectFile(item)
            if (direct != null && direct.isFile && (hasReadOnlyFlag || direct.canWrite())) {
                directPaths.add(direct.absolutePath)
            } else {
                val ext = item.name.substringAfterLast('.', "bin")
                val tmp = File(stageDir, "${System.nanoTime()}_${item.id}.$ext")
                val copied = runCatching {
                    context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                        FileOutputStream(tmp).use { output -> input.copyTo(output) }
                    } != null
                }.getOrDefault(false)
                if (copied) {
                    stagedItems.add(item to tmp)
                } else {
                    runCatching { tmp.delete() }
                }
            }
        }

        val allTargets = directPaths + stagedItems.map { it.second.absolutePath }
        if (allTargets.isEmpty()) {
            return@withContext ExecutionResult(-3, "", "Could not access any target files")
        }

        onProgress?.invoke(0, items.size)
        val res = runRawArgs(context, normalizedArgs + allTargets)

        // Write modified staged files back through MediaStore ContentResolver
        val copyBackFailures = ArrayList<String>()
        val failedCopyBackUris = HashSet<String>()
        if (!hasReadOnlyFlag && res.isSuccess) {
            for ((item, tmp) in stagedItems) {
                if (!tmp.isFile || tmp.length() <= 0L) {
                    copyBackFailures.add("${item.name}: staged output missing or empty")
                    failedCopyBackUris.add(item.uri)
                    continue
                }
                val copyResult = runCatching {
                    val out = context.contentResolver.openOutputStream(Uri.parse(item.uri), "wt")
                        ?: throw java.io.IOException("Could not open output stream")
                    out.use { stream ->
                        tmp.inputStream().use { inp -> inp.copyTo(stream) }
                    }
                }
                if (copyResult.isFailure) {
                    val reason = copyResult.exceptionOrNull()?.message ?: "copy-back failed"
                    copyBackFailures.add("${item.name}: $reason")
                    failedCopyBackUris.add(item.uri)
                }
            }
        }

        stagedItems.forEach { (_, tmp) -> runCatching { tmp.delete() } }

        if (!hasReadOnlyFlag && res.isSuccess) {
            val succeededItems = if (failedCopyBackUris.isEmpty()) items else items.filterNot { it.uri in failedCopyBackUris }
            if (succeededItems.isNotEmpty()) {
                refreshStoresAfterExternalWrite(context, succeededItems)
            }
        }
        onProgress?.invoke(items.size, items.size)
        if (copyBackFailures.isNotEmpty()) {
            val detail = copyBackFailures.joinToString("; ")
            val combinedErr = listOf(res.stderr.trim(), "Copy-back failed: $detail").filter { it.isNotEmpty() }.joinToString("\n")
            ExecutionResult(
                exitCode = if (res.exitCode != 0) res.exitCode else -4,
                stdout = res.stdout,
                stderr = combinedErr
            )
        } else {
            res
        }
    }

    private fun refreshStoresAfterExternalWrite(context: Context, items: List<MediaItem>) {
        val store = UnifiedMetadataStore.getInstance(context)
        val mapCache = PhotoMapLocationCache.getInstance(context)
        val exifCache = ExifMetadataCache.getInstance(context)
        val updatedList = ArrayList<UnifiedMediaMetadata>(items.size)
        for (item in items) {
            val fresh = runCatching {
                UnifiedMetadataExtractor.extract(context, item, includeAllTags = false)
            }.getOrNull() ?: continue
            updatedList.add(fresh)
            mapCache.save(
                item.uri,
                if (fresh.latitude != null && fresh.longitude != null) GeoPoint(fresh.latitude, fresh.longitude) else null
            )
            exifCache.saveEntry(
                ExifMetadataCache.CachedExif(
                    mediaUri = item.uri,
                    make = fresh.make,
                    model = fresh.model,
                    lens = fresh.lens,
                    iso = fresh.iso,
                    aperture = fresh.aperture,
                    shutterSeconds = fresh.shutterSeconds,
                    focalLengthMm = fresh.focalLengthMm,
                    focalLength35mm = fresh.focalLength35mm,
                    flashFired = fresh.flashFired,
                    software = fresh.software,
                    whiteBalance = fresh.whiteBalance,
                    hasExif = fresh.hasExif
                ),
                sizeBytes = item.sizeBytes,
                dateModifiedSeconds = System.currentTimeMillis() / 1000L
            )
        }
        if (updatedList.isNotEmpty()) {
            store.saveBatch(updatedList)
        }
        MetadataSyncEvents.notifyBatchMutated(items.map { it.uri })
    }

    private fun resolveDirectFile(item: MediaItem): File? {
        if (item.relativePath.isBlank() || item.name.isBlank()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            return null
        }
        val root = runCatching { Environment.getExternalStorageDirectory() }.getOrNull() ?: File("/storage/emulated/0")
        return File(File(root, item.relativePath.trim().trimStart('/')), item.name)
    }
}
