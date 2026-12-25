package com.amresalehin.emregallery.studio.backup

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.amresalehin.emregallery.core.preferences.galleryDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Exports, validates, and restores expanded `.emrebak` v2 payloads:
 * - Non-secret DataStore (`emre_gallery`) preferences (including photo stack curation with URI remapping)
 * - Non-secret SharedPreferences stores (metadata presets, web clipper, search/indexing/STT/face settings)
 * - App-local file stores under `filesDir`: Batch Organizer, Date Fixer, Speech Transcripts & Audio,
 *   Google Timeline Session, and (encryption-gated) Locked Folder Vault.
 */
internal object BackupExpandedDataHelper {

    const val APP_SETTINGS_ENTRY = "app_settings.json"
    private const val FILES_PREFIX = "files/"

    private const val KEY_PHOTO_STACK_TOP_PICKS = "photo_stack_top_picks_json"
    private const val KEY_UNSTACKED_PHOTO_STACK_IDS = "unstacked_photo_stack_ids"

    private val SHARED_PREF_STORES = listOf(
        "emre_metadata_presets",
        "emre_web_clipper_prefs",
        "emre_search_settings",
        "timeline_geotag_settings",
        "ocr_indexing_settings",
        "semantic_indexing_settings",
        "speech_to_text_prefs",
        "face_recognition_settings"
    )

    // DataStore keys already handled by collections.json or tied to device-local security/UI state.
    private val EXCLUDED_DATASTORE_KEYS = setOf(
        "favourites",
        "archive",
        "custom_albums",
        "custom_tags",
        "custom_people",
        "recent_searches",
        "trash_bin",
        "locked_folder_uris",
        "pin_hash",
        "biometric_enabled",
        "home_scroll_index",
        "home_scroll_offset",
        "welcome_completed"
    )

    private val SECRET_KEY_TOKENS = listOf(
        "api_key",
        "apikey",
        "token",
        "secret",
        "password",
        "passphrase",
        "pin_hash",
        "pin_salt",
        "credential",
        "auth_",
        "_auth",
        "cookie",
        "session_key",
        "private_key",
        "rclone_config",
        "encryption_key",
        "access_key"
    )

    private fun isSecretKeyName(key: String): Boolean {
        val lower = key.lowercase(Locale.US)
        if (lower == "pin" || lower == "passcode") return true
        return SECRET_KEY_TOKENS.any { lower.contains(it) }
    }

    // -------------------------------------------------------------------------
    // Local Summary Helpers
    // -------------------------------------------------------------------------

    fun computeCategoryExtraBytes(context: Context, category: BackupCategory): Long {
        val filesDir = context.filesDir
        return when (category) {
            BackupCategory.SETTINGS_AND_WORKFLOWS -> {
                var total = directorySizeBytes(File(filesDir, "batch_organizer"))
                val dateFixer = File(filesDir, "emre_date_fixer_store.json")
                if (dateFixer.isFile) total += dateFixer.length()
                val dataStoreFile = File(filesDir, "datastore/emre_gallery.preferences_pb")
                if (dataStoreFile.isFile) total += dataStoreFile.length()
                val sharedPrefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
                for (name in SHARED_PREF_STORES) {
                    val xml = File(sharedPrefsDir, "$name.xml")
                    if (xml.isFile) total += xml.length()
                }
                total
            }
            BackupCategory.TRANSCRIPTS_AND_TIMELINE -> {
                directorySizeBytes(File(filesDir, "speech_transcripts")) +
                    directorySizeBytes(File(filesDir, "speech_audio")) +
                    directorySizeBytes(File(filesDir, "timeline_session"))
            }
            BackupCategory.LOCKED_VAULT -> {
                directorySizeBytes(File(filesDir, "locked_vault"))
            }
            else -> 0L
        }
    }

    fun countWorkflowFiles(context: Context): Int {
        var count = countRegularFiles(File(context.filesDir, "batch_organizer"))
        if (File(context.filesDir, "emre_date_fixer_store.json").isFile) count++
        return count
    }

    fun countTranscriptEntries(context: Context): Int {
        val historyFile = File(context.filesDir, "speech_transcripts/history.json")
        if (!historyFile.isFile || historyFile.length() == 0L) return 0
        return runCatching {
            val raw = historyFile.readText(Charsets.UTF_8).trim()
            when {
                raw.startsWith("[") -> JSONArray(raw).length()
                raw.startsWith("{") -> {
                    val obj = JSONObject(raw)
                    obj.optJSONArray("entries")?.length()
                        ?: obj.optJSONArray("items")?.length()
                        ?: obj.optJSONArray("transcripts")?.length()
                        ?: 0
                }
                else -> 0
            }
        }.getOrDefault(0)
    }

    fun countTimelineFiles(context: Context): Int =
        countRegularFiles(File(context.filesDir, "timeline_session"))

    fun countLockedVaultFiles(context: Context): Int =
        countRegularFiles(File(context.filesDir, "locked_vault"))

    private fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    private fun countRegularFiles(dir: File): Int {
        if (!dir.isDirectory) return 0
        var count = 0
        dir.walkTopDown().forEach { f ->
            if (f.isFile) count++
        }
        return count
    }

    // -------------------------------------------------------------------------
    // Settings (DataStore + SharedPreferences) Export & Restore
    // -------------------------------------------------------------------------

    suspend fun exportAppSettingsJson(
        context: Context,
        referencedUrisOut: MutableSet<String>
    ): String {
        val root = JSONObject()
        root.put("version", 1)

        // 1. Export non-secret DataStore preferences
        val dsObj = JSONObject()
        val prefs = runCatching { context.galleryDataStore.data.first() }.getOrNull()
        if (prefs != null) {
            for ((key, value) in prefs.asMap()) {
                val name = key.name
                if (name in EXCLUDED_DATASTORE_KEYS || isSecretKeyName(name)) continue
                if (name == KEY_PHOTO_STACK_TOP_PICKS && value is String) {
                    collectStackTopPickUris(value, referencedUrisOut)
                }
                encodeTypedValue(value)?.let { dsObj.put(name, it) }
            }
        }
        root.put("datastore", dsObj)

        // 2. Export non-secret SharedPreferences stores
        val spRoot = JSONObject()
        for (storeName in SHARED_PREF_STORES) {
            val sp = context.getSharedPreferences(storeName, Context.MODE_PRIVATE)
            val allEntries = sp.all
            if (allEntries.isEmpty()) continue
            val storeObj = JSONObject()
            for ((k, v) in allEntries) {
                if (isSecretKeyName(k) || v == null) continue
                encodeTypedValue(v)?.let { storeObj.put(k, it) }
            }
            if (storeObj.length() > 0) {
                spRoot.put(storeName, storeObj)
            }
        }
        root.put("sharedPreferences", spRoot)

        return root.toString()
    }

    fun isValidAppSettingsJson(rawJson: String): Boolean {
        if (rawJson.isBlank()) return false
        return runCatching {
            val root = JSONObject(rawJson)
            root.has("datastore") || root.has("sharedPreferences")
        }.getOrDefault(false)
    }

    suspend fun restoreAppSettingsJson(
        context: Context,
        rawJson: String,
        uriMap: Map<String, String>,
        replaceExisting: Boolean
    ) {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return

        // 1. Restore DataStore preferences
        val dsObj = root.optJSONObject("datastore")
        if (dsObj != null && dsObj.length() > 0) {
            context.galleryDataStore.edit { mutablePrefs ->
                val keys = dsObj.keys()
                while (keys.hasNext()) {
                    val keyName = keys.next()
                    if (keyName in EXCLUDED_DATASTORE_KEYS || isSecretKeyName(keyName)) continue
                    val entry = dsObj.optJSONObject(keyName) ?: continue
                    val type = entry.optString("type")

                    // Special merge/remap handling for photo stack curation keys
                    if (keyName == KEY_PHOTO_STACK_TOP_PICKS && type == "string") {
                        val incomingRaw = entry.optString("value", "")
                        val remappedIncoming = remapStackTopPicksJson(incomingRaw, uriMap)
                        val prefKey = stringPreferencesKey(keyName)
                        if (replaceExisting || !mutablePrefs.contains(prefKey)) {
                            mutablePrefs[prefKey] = remappedIncoming
                        } else {
                            val existing = mutablePrefs[prefKey].orEmpty()
                            mutablePrefs[prefKey] = mergeStackTopPicksJson(existing, remappedIncoming)
                        }
                        continue
                    }
                    if (keyName == KEY_UNSTACKED_PHOTO_STACK_IDS && type == "string_set") {
                        val incomingSet = decodeStringSet(entry.optJSONArray("value"))
                        val prefKey = stringSetPreferencesKey(keyName)
                        if (replaceExisting || !mutablePrefs.contains(prefKey)) {
                            mutablePrefs[prefKey] = incomingSet
                        } else {
                            val existing = mutablePrefs[prefKey] ?: emptySet()
                            mutablePrefs[prefKey] = existing + incomingSet
                        }
                        continue
                    }

                    when (type) {
                        "boolean" -> {
                            val k = booleanPreferencesKey(keyName)
                            if (replaceExisting || !mutablePrefs.contains(k)) {
                                mutablePrefs[k] = entry.optBoolean("value")
                            }
                        }
                        "int" -> {
                            val k = intPreferencesKey(keyName)
                            if (replaceExisting || !mutablePrefs.contains(k)) {
                                mutablePrefs[k] = entry.optInt("value")
                            }
                        }
                        "long" -> {
                            val k = longPreferencesKey(keyName)
                            if (replaceExisting || !mutablePrefs.contains(k)) {
                                mutablePrefs[k] = entry.optLong("value")
                            }
                        }
                        "float" -> {
                            val k = floatPreferencesKey(keyName)
                            if (replaceExisting || !mutablePrefs.contains(k)) {
                                mutablePrefs[k] = entry.optDouble("value").toFloat()
                            }
                        }
                        "double" -> {
                            val k = doublePreferencesKey(keyName)
                            if (replaceExisting || !mutablePrefs.contains(k)) {
                                mutablePrefs[k] = entry.optDouble("value")
                            }
                        }
                        "string" -> {
                            val k = stringPreferencesKey(keyName)
                            if (replaceExisting || !mutablePrefs.contains(k)) {
                                mutablePrefs[k] = entry.optString("value")
                            }
                        }
                        "string_set" -> {
                            val k = stringSetPreferencesKey(keyName)
                            if (replaceExisting || !mutablePrefs.contains(k)) {
                                mutablePrefs[k] = decodeStringSet(entry.optJSONArray("value"))
                            }
                        }
                    }
                }
            }
        }

        // 2. Restore SharedPreferences stores
        val spRoot = root.optJSONObject("sharedPreferences")
        if (spRoot != null && spRoot.length() > 0) {
            val allowedStores = SHARED_PREF_STORES.toSet()
            val storeNames = spRoot.keys()
            while (storeNames.hasNext()) {
                val storeName = storeNames.next()
                if (storeName !in allowedStores) continue
                val storeObj = spRoot.optJSONObject(storeName) ?: continue
                val sp = context.getSharedPreferences(storeName, Context.MODE_PRIVATE)
                val editor = sp.edit()
                val keys = storeObj.keys()
                while (keys.hasNext()) {
                    val keyName = keys.next()
                    if (isSecretKeyName(keyName)) continue
                    if (!replaceExisting && sp.contains(keyName)) continue
                    val entry = storeObj.optJSONObject(keyName) ?: continue
                    when (entry.optString("type")) {
                        "boolean" -> editor.putBoolean(keyName, entry.optBoolean("value"))
                        "int" -> editor.putInt(keyName, entry.optInt("value"))
                        "long" -> editor.putLong(keyName, entry.optLong("value"))
                        "float" -> editor.putFloat(keyName, entry.optDouble("value").toFloat())
                        "string" -> editor.putString(keyName, entry.optString("value"))
                        "string_set" -> editor.putStringSet(keyName, decodeStringSet(entry.optJSONArray("value")))
                    }
                }
                editor.apply()
            }
        }
    }

    private fun encodeTypedValue(value: Any?): JSONObject? {
        return when (value) {
            is Boolean -> JSONObject().put("type", "boolean").put("value", value)
            is Int -> JSONObject().put("type", "int").put("value", value)
            is Long -> JSONObject().put("type", "long").put("value", value)
            is Float -> if (value.isFinite()) JSONObject().put("type", "float").put("value", value.toDouble()) else null
            is Double -> if (value.isFinite()) JSONObject().put("type", "double").put("value", value) else null
            is String -> JSONObject().put("type", "string").put("value", value)
            is Set<*> -> {
                val arr = JSONArray()
                value.forEach { item -> if (item is String) arr.put(item) }
                JSONObject().put("type", "string_set").put("value", arr)
            }
            else -> null
        }
    }

    private fun decodeStringSet(arr: JSONArray?): Set<String> {
        if (arr == null) return emptySet()
        val out = LinkedHashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optString(i)?.let { out.add(it) }
        }
        return out
    }

    private fun collectStackTopPickUris(rawJson: String, out: MutableSet<String>) {
        if (rawJson.isBlank()) return
        runCatching {
            val obj = JSONObject(rawJson)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val uri = obj.optString(keys.next())
                if (uri.isNotBlank()) out.add(uri)
            }
        }
    }

    private fun remapStackTopPicksJson(rawJson: String, uriMap: Map<String, String>): String {
        if (rawJson.isBlank() || uriMap.isEmpty()) return rawJson
        return runCatching {
            val obj = JSONObject(rawJson)
            val remapped = JSONObject()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val stackId = keys.next()
                val oldUri = obj.optString(stackId)
                if (oldUri.isNotBlank()) {
                    remapped.put(stackId, uriMap[oldUri] ?: oldUri)
                }
            }
            remapped.toString()
        }.getOrDefault(rawJson)
    }

    private fun mergeStackTopPicksJson(existingRaw: String, incomingRaw: String): String {
        val merged = runCatching {
            if (existingRaw.isBlank()) JSONObject() else JSONObject(existingRaw)
        }.getOrElse { JSONObject() }
        runCatching {
            if (incomingRaw.isNotBlank()) {
                val incoming = JSONObject(incomingRaw)
                val keys = incoming.keys()
                while (keys.hasNext()) {
                    val stackId = keys.next()
                    if (!merged.has(stackId)) {
                        merged.put(stackId, incoming.optString(stackId))
                    }
                }
            }
        }
        return merged.toString()
    }

    // -------------------------------------------------------------------------
    // App-Local File Stores Export & Restore
    // -------------------------------------------------------------------------

    fun collectCategoryFileSpecs(
        context: Context,
        categories: Set<BackupCategory>
    ): List<Pair<String, File>> {
        val filesDir = context.filesDir
        val specs = ArrayList<Pair<String, File>>()

        if (BackupCategory.SETTINGS_AND_WORKFLOWS in categories) {
            collectDirectoryFiles(File(filesDir, "batch_organizer"), "${FILES_PREFIX}batch_organizer", specs)
            val dateFixer = File(filesDir, "emre_date_fixer_store.json")
            if (dateFixer.isFile && dateFixer.length() > 0L) {
                specs.add("${FILES_PREFIX}emre_date_fixer_store.json" to dateFixer)
            }
        }

        if (BackupCategory.TRANSCRIPTS_AND_TIMELINE in categories) {
            collectDirectoryFiles(File(filesDir, "speech_transcripts"), "${FILES_PREFIX}speech_transcripts", specs)
            collectDirectoryFiles(File(filesDir, "speech_audio"), "${FILES_PREFIX}speech_audio", specs)
            collectDirectoryFiles(File(filesDir, "timeline_session"), "${FILES_PREFIX}timeline_session", specs)
        }

        if (BackupCategory.LOCKED_VAULT in categories) {
            collectDirectoryFiles(File(filesDir, "locked_vault"), "${FILES_PREFIX}locked_vault", specs)
        }

        return specs
    }

    private fun collectDirectoryFiles(
        rootDir: File,
        zipPrefix: String,
        out: MutableList<Pair<String, File>>
    ) {
        if (!rootDir.isDirectory) return
        val rootPath = rootDir.canonicalPath
        rootDir.walkTopDown().forEach { file ->
            if (!file.isFile) return@forEach
            val rel = runCatching {
                val fPath = file.canonicalPath
                if (fPath.startsWith(rootPath + File.separator)) {
                    fPath.substring(rootPath.length + 1).replace(File.separatorChar, '/')
                } else null
            }.getOrNull() ?: return@forEach
            if (rel.isNotBlank()) {
                out.add("$zipPrefix/$rel" to file)
            }
        }
    }

    fun restoreCategoryFiles(
        context: Context,
        extractedDir: File,
        categories: Set<BackupCategory>,
        replaceExisting: Boolean
    ) {
        val stagedFilesRoot = File(extractedDir, "files")
        if (!stagedFilesRoot.isDirectory) return
        val destFilesDir = context.filesDir

        if (BackupCategory.SETTINGS_AND_WORKFLOWS in categories) {
            restoreDirectory(
                stagedDir = File(stagedFilesRoot, "batch_organizer"),
                destDir = File(destFilesDir, "batch_organizer"),
                replaceExisting = replaceExisting
            )
            restoreSingleFile(
                stagedFile = File(stagedFilesRoot, "emre_date_fixer_store.json"),
                destFile = File(destFilesDir, "emre_date_fixer_store.json"),
                replaceExisting = replaceExisting
            )
        }

        if (BackupCategory.TRANSCRIPTS_AND_TIMELINE in categories) {
            restoreDirectory(
                stagedDir = File(stagedFilesRoot, "speech_transcripts"),
                destDir = File(destFilesDir, "speech_transcripts"),
                replaceExisting = replaceExisting
            )
            restoreDirectory(
                stagedDir = File(stagedFilesRoot, "speech_audio"),
                destDir = File(destFilesDir, "speech_audio"),
                replaceExisting = replaceExisting
            )
            restoreDirectory(
                stagedDir = File(stagedFilesRoot, "timeline_session"),
                destDir = File(destFilesDir, "timeline_session"),
                replaceExisting = replaceExisting
            )
        }

        if (BackupCategory.LOCKED_VAULT in categories) {
            restoreDirectory(
                stagedDir = File(stagedFilesRoot, "locked_vault"),
                destDir = File(destFilesDir, "locked_vault"),
                replaceExisting = replaceExisting
            )
        }
    }

    private fun restoreDirectory(
        stagedDir: File,
        destDir: File,
        replaceExisting: Boolean
    ) {
        if (!stagedDir.isDirectory) return
        val stagedRootPath = stagedDir.canonicalPath
        destDir.mkdirs()
        val destRootCanonical = destDir.canonicalPath + File.separator

        if (replaceExisting) {
            destDir.listFiles()?.forEach { child ->
                runCatching { child.deleteRecursively() }
            }
        }

        stagedDir.walkTopDown().forEach { src ->
            if (!src.isFile) return@forEach
            val rel = runCatching {
                val p = src.canonicalPath
                if (p.startsWith(stagedRootPath + File.separator)) {
                    p.substring(stagedRootPath.length + 1)
                } else null
            }.getOrNull() ?: return@forEach
            val target = File(destDir, rel)
            val targetCanonical = runCatching { target.canonicalPath }.getOrNull() ?: return@forEach
            if (!targetCanonical.startsWith(destRootCanonical)) return@forEach
            if (!replaceExisting && target.exists()) return@forEach
            target.parentFile?.mkdirs()
            src.copyTo(target, overwrite = true)
        }
    }

    private fun restoreSingleFile(
        stagedFile: File,
        destFile: File,
        replaceExisting: Boolean
    ) {
        if (!stagedFile.isFile) return
        if (!replaceExisting && destFile.exists()) return
        destFile.parentFile?.mkdirs()
        stagedFile.copyTo(destFile, overwrite = true)
    }
}
