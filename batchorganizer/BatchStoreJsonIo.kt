package com.amresalehin.emregallery.studio.batchorganizer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atomic JSON + `.bak` persistence primitives and shared JSON parsing extensions
 * for the Batch Organizer store.
 */
internal object BatchStoreJsonIo {

    private const val DIR_NAME = "batch_organizer"

    internal fun storeDir(context: Context): File =
        File((context.applicationContext ?: context).filesDir, DIR_NAME).apply { mkdirs() }

    internal fun readJsonArray(file: File): JSONArray? {
        val primary = runCatching {
            if (file.isFile) JSONArray(file.readText(Charsets.UTF_8)) else null
        }.getOrNull()
        if (primary != null) return primary
        val bak = File(file.parentFile, "${file.name}.bak")
        return runCatching {
            if (bak.isFile) JSONArray(bak.readText(Charsets.UTF_8)) else null
        }.getOrNull()
    }

    internal fun writeJsonArrayAtomic(file: File, array: JSONArray) {
        val dir = file.parentFile ?: return
        dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        val bak = File(dir, "${file.name}.bak")
        runCatching {
            val content = array.toString(2)
            tmp.writeText(content, Charsets.UTF_8)
            if (file.exists()) {
                file.copyTo(bak, overwrite = true)
            }
            if (!tmp.renameTo(file)) {
                file.writeText(content, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}

internal fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotEmpty() } }
}

internal fun JSONObject.optNullableString(key: String): String? =
    if (has(key) && !isNull(key)) optString(key) else null

internal inline fun <reified T : Enum<T>> enumOrDefault(name: String, default: T): T =
    enumValues<T>().firstOrNull { it.name == name } ?: default
