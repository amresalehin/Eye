package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Persistence for `rclone.conf` and saved sync tasks, INI section merging,
 * and Round Sync / Emre ZIP & INI backup import/export.
 */
internal object RcloneConfigBackupStore {

    fun loadSavedTasks(context: Context): List<RcloneSavedTask> {
        val prefs = context.getSharedPreferences("emre_rclone_tasks", Context.MODE_PRIVATE)
        val raw = prefs.getString("tasks_json", null) ?: return emptyList()
        return parseSavedTasks(raw)
    }

    fun saveTasks(context: Context, tasks: List<RcloneSavedTask>) {
        val prefs = context.getSharedPreferences("emre_rclone_tasks", Context.MODE_PRIVATE)
        prefs.edit().putString("tasks_json", serializeSavedTasks(tasks)).apply()
    }

    internal fun serializeSavedTasks(tasks: List<RcloneSavedTask>): String {
        val arr = JSONArray()
        tasks.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("remoteName", t.remoteName)
                    put("remotePath", t.remotePath)
                    put("localPath", t.localPath)
                    put("mode", t.mode.name)
                    put("direction", t.direction.name)
                    put("bisyncResync", t.bisyncResync)
                }
            )
        }
        return arr.toString()
    }

    internal fun parseSavedTasks(json: String): List<RcloneSavedTask> = runCatching {
        val arr = JSONArray(json)
        val out = ArrayList<RcloneSavedTask>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val mode = runCatching { RcloneTransferMode.valueOf(obj.optString("mode")) }
                .getOrDefault(RcloneTransferMode.COPY)
            val direction = runCatching { RcloneTaskDirection.valueOf(obj.optString("direction")) }
                .getOrDefault(RcloneTaskDirection.UPLOAD)
            val id = obj.optString("id").ifBlank { continue }
            val remoteName = obj.optString("remoteName").ifBlank { continue }
            out.add(
                RcloneSavedTask(
                    id = id,
                    title = obj.optString("title").ifBlank { "$remoteName ${mode.label}" },
                    remoteName = remoteName,
                    remotePath = obj.optString("remotePath"),
                    localPath = obj.optString("localPath"),
                    mode = mode,
                    direction = direction,
                    bisyncResync = obj.optBoolean("bisyncResync", false)
                )
            )
        }
        out
    }.getOrDefault(emptyList())

    suspend fun readConfigText(context: Context): String = withContext(Dispatchers.IO) {
        val file = RcloneNativeBridge.configFile(context)
        if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("") else ""
    }

    /**
     * Forces librclone to reload `rclone.conf` from disk and invalidates cached
     * backend instances so newly imported or edited credentials apply immediately
     * without restarting the app.
     */
    suspend fun reloadConfig(context: Context) {
        RcloneDirectoryCache.invalidateDirectoryCache(context = context)
        val file = RcloneNativeBridge.configFile(context)
        if (!RcloneNativeBridge.isAvailable(context)) return
        runCatching {
            val payload = JSONObject().put("path", file.absolutePath).toString()
            RcloneNativeBridge.rpc(context, "config/setpath", payload)
        }
        runCatching {
            RcloneNativeBridge.rpc(context, "fscache/clear", "{}")
        }
    }

    suspend fun writeConfigText(context: Context, content: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val file = RcloneNativeBridge.configFile(context)
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
            reloadConfig(context)
            file
        }
    }

    fun parseConfigSectionNames(configText: String): List<String> {
        val names = LinkedHashSet<String>()
        configText.lineSequence().forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length > 2) {
                val section = trimmed.substring(1, trimmed.length - 1).trim()
                if (section.isNotEmpty()) names.add(section)
            }
        }
        return names.toList()
    }

    /**
     * Merges INI `[remote]` sections from [incoming] into [existing].
     * Matching remote names are updated with the incoming definition; all other
     * existing remotes are preserved in order.
     */
    fun mergeRcloneConfigs(existing: String, incoming: String): String {
        fun parseSections(text: String): LinkedHashMap<String, MutableList<String>> {
            val map = LinkedHashMap<String, MutableList<String>>()
            var currentKey = ""
            text.lineSequence().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length > 2) {
                    currentKey = trimmed.substring(1, trimmed.length - 1).trim()
                    map[currentKey] = mutableListOf(trimmed)
                } else if (currentKey.isNotEmpty()) {
                    map.getOrPut(currentKey) { mutableListOf("[$currentKey]") }.add(line)
                }
            }
            return map
        }

        val merged = parseSections(existing)
        val inc = parseSections(incoming)
        for ((k, lines) in inc) {
            merged[k] = lines
        }
        return merged.values.joinToString("\n\n") { lines ->
            lines.dropLastWhile { it.isBlank() }.joinToString("\n")
        }.trimEnd() + if (merged.isNotEmpty()) "\n" else ""
    }

    /**
     * Parses either a standalone `rclone.conf` INI file or a Round Sync / Emre
     * backup `.zip` archive (containing `rclone.conf` and optional `tasks.json`).
     */
    fun parseImportedBytes(bytes: ByteArray): Result<RcloneEngine.RcloneBackupPayload> = runCatching {
        if (bytes.isEmpty()) error("Selected file is empty")
        val isZip = bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte() || bytes[2] == 0x07.toByte()) &&
            (bytes[3] == 0x04.toByte() || bytes[3] == 0x06.toByte() || bytes[3] == 0x08.toByte())

        if (isZip) {
            var confText: String? = null
            var tasksText: String? = null
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val lower = entry.name.lowercase()
                        when {
                            lower == "rclone.conf" || lower.endsWith("/rclone.conf") || (confText == null && lower.endsWith(".conf")) -> {
                                confText = zis.readBytes().toString(Charsets.UTF_8)
                            }
                            lower == "tasks.json" || lower.endsWith("/tasks.json") -> {
                                tasksText = zis.readBytes().toString(Charsets.UTF_8)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            val resolvedConf = confText ?: error("No rclone.conf found inside backup zip")
            val parsedTasks = tasksText?.let { parseSavedTasks(it) }
            RcloneEngine.RcloneBackupPayload(
                configText = resolvedConf,
                savedTasks = parsedTasks,
                isZipBackup = true
            )
        } else {
            val text = bytes.toString(Charsets.UTF_8)
            val sections = parseConfigSectionNames(text)
            if (sections.isEmpty()) {
                error("File does not look like a valid rclone.conf (no [remote] sections found)")
            }
            RcloneEngine.RcloneBackupPayload(
                configText = text,
                savedTasks = null,
                isZipBackup = false
            )
        }
    }

    fun buildBackupZipBytes(configText: String, savedTasks: List<RcloneSavedTask>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("rclone.conf"))
            zos.write(configText.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("tasks.json"))
            zos.write(serializeSavedTasks(savedTasks).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        merge: Boolean
    ): Result<RcloneEngine.RcloneImportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not open selected file")
            val payload = parseImportedBytes(bytes).getOrThrow()
            val finalConf = if (merge) {
                val current = readConfigText(context)
                if (current.isBlank()) payload.configText else mergeRcloneConfigs(current, payload.configText)
            } else {
                payload.configText
            }
            writeConfigText(context, finalConf).getOrThrow()

            var importedTasks = 0
            val incomingTasks = payload.savedTasks
            if (!incomingTasks.isNullOrEmpty()) {
                val mergedTasks = if (merge) {
                    val existing = loadSavedTasks(context)
                    val existingIds = existing.map { it.id }.toSet()
                    val added = incomingTasks.filterNot { it.id in existingIds }
                    importedTasks = added.size
                    existing + added
                } else {
                    importedTasks = incomingTasks.size
                    incomingTasks
                }
                saveTasks(context, mergedTasks)
            }

            RcloneEngine.RcloneImportSummary(
                remoteNames = parseConfigSectionNames(payload.configText),
                importedTaskCount = importedTasks,
                merged = merge,
                wasZipBackup = payload.isZipBackup
            )
        }
    }

    private fun openWritableStream(context: Context, uri: Uri) =
        runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: context.contentResolver.openOutputStream(uri, "w")
            ?: context.contentResolver.openOutputStream(uri)

    suspend fun exportConfigToUri(context: Context, uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val conf = readConfigText(context)
            openWritableStream(context, uri)?.use { out ->
                out.write(conf.toByteArray(Charsets.UTF_8))
            } ?: error("Could not open destination file")
        }
    }

    suspend fun exportBackupZipToUri(context: Context, uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val conf = readConfigText(context)
            val tasks = loadSavedTasks(context)
            val zipBytes = buildBackupZipBytes(conf, tasks)
            openWritableStream(context, uri)?.use { out ->
                out.write(zipBytes)
            } ?: error("Could not open destination file")
        }
    }
}
