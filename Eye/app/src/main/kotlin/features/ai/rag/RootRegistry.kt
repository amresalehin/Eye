package com.amresalehin.emregallery.ai.rag

import android.content.Context
import android.os.Environment
import java.io.File
import java.util.Locale
import com.amresalehin.emregallery.notes.*

/** Vault root resolution, custom root preferences, indexed local folders, and full-storage root discovery. */
internal object VaultRootAndIndexRegistry {

    private const val DEFAULT_VAULT_DIR_NAME = "EmreVault"

    private const val PREFS_NAME = "emre_pkm_prefs"

    private const val KEY_VAULT_ROOT = "vault_root_path"

    private const val KEY_INDEXED_FOLDERS = "indexed_local_folders"

    private const val KEY_FULL_STORAGE_INDEXING = "kb_full_storage_indexing"

    private fun isDirectoryWritable(dir: File): Boolean {
        return runCatching {
            if (!dir.exists() && !dir.mkdirs()) return@runCatching false
            dir.isDirectory && dir.canWrite()
        }.getOrDefault(false)
    }

    fun resolveVaultRoot(context: Context): File {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val customPath = prefs.getString(KEY_VAULT_ROOT, null)?.trim()
        if (!customPath.isNullOrEmpty()) {
            val customDir = File(customPath)
            if (isDirectoryWritable(customDir)) {
                return customDir
            }
        }
        val fallback = File(appCtx.filesDir, DEFAULT_VAULT_DIR_NAME)
        runCatching { if (!fallback.exists()) fallback.mkdirs() }
        return fallback
    }

    fun setCustomVaultRoot(context: Context, path: String?) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            if (path.isNullOrBlank()) remove(KEY_VAULT_ROOT) else putString(KEY_VAULT_ROOT, path.trim())
        }.apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun getIndexedFolders(context: Context): List<File> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getStringSet(KEY_INDEXED_FOLDERS, emptySet()).orEmpty()
        return raw.mapNotNull { path ->
            val trimmed = path.trim()
            if (trimmed.isEmpty()) null else File(trimmed)
        }.distinctBy { it.absolutePath }.sortedBy { it.absolutePath.lowercase(Locale.ROOT) }
    }

    fun addIndexedFolder(context: Context, path: String): Boolean {
        val clean = path.trim()
        if (clean.isEmpty()) return false
        val dir = File(clean)
        if (!dir.exists() || !dir.isDirectory) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = LinkedHashSet(prefs.getStringSet(KEY_INDEXED_FOLDERS, emptySet()).orEmpty())
        updated.add(dir.absolutePath)
        prefs.edit().putStringSet(KEY_INDEXED_FOLDERS, updated).apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
        return true
    }

    fun replaceIndexedFolders(context: Context, paths: Collection<String>) {
        val cleaned = LinkedHashSet<String>()
        for (raw in paths) {
            val clean = raw.trim()
            if (clean.isEmpty()) continue
            val dir = File(clean)
            if (dir.exists() && dir.isDirectory) {
                cleaned.add(dir.absolutePath)
            }
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY_INDEXED_FOLDERS, cleaned).apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun removeIndexedFolder(context: Context, path: String) {
        val clean = path.trim()
        if (clean.isEmpty()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updated = LinkedHashSet(prefs.getStringSet(KEY_INDEXED_FOLDERS, emptySet()).orEmpty())
        updated.remove(clean)
        updated.remove(File(clean).absolutePath)
        prefs.edit().putStringSet(KEY_INDEXED_FOLDERS, updated).apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun isFullStorageIndexingEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_FULL_STORAGE_INDEXING, true)
    }

    fun setFullStorageIndexingEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_FULL_STORAGE_INDEXING, enabled).apply()
        UnifiedKnowledgeIndexer.invalidateCountCache()
        KnowledgeLinkEvents.notifyChanged()
    }

    fun resolveFullExternalStorageRoot(): File? {
        return runCatching {
            Environment.getExternalStorageDirectory()
                ?.takeIf { it.exists() && it.isDirectory && it.canRead() }
        }.getOrNull()
    }

    fun isFolderIndexed(context: Context, path: String): Boolean {
        val target = File(path.trim()).absolutePath
        val vaultPath = resolveVaultRoot(context).absolutePath
        if (target == vaultPath) return true
        if (isFullStorageIndexingEnabled(context)) {
            val extRoot = resolveFullExternalStorageRoot()?.absolutePath
            if (extRoot != null && UnifiedKnowledgeIndexer.isPathInsideRoot(target, extRoot)) {
                return true
            }
        }
        return getIndexedFolders(context).any { it.absolutePath == target }
    }

    /**
     * Returns all knowledge roots to crawl/search: the primary Vault root (`isVault = true`),
     * full external storage (`isVault = false`) by default when [isFullStorageIndexingEnabled] is true,
     * and any additional user-added folders outside external storage, deduplicated.
     */
    /**
     * Full-storage-first knowledge root resolution:
     * 1. Primary root is Full Device Storage (`Environment.getExternalStorageDirectory()`) whenever
     *    readable and full-storage indexing is enabled (default = true).
     * 2. App notes/clips directory (`resolveVaultRoot`) is included only if it lies outside
     *    external storage (e.g., app-private `filesDir`) so nothing is crawled twice.
     * 3. Any additional user-added folders outside external storage are appended, deduplicated.
     */
    fun getAllKnowledgeRoots(context: Context): List<Pair<File, Boolean>> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<Pair<File, Boolean>>()
        val fullStorageRoot = if (isFullStorageIndexingEnabled(context)) {
            resolveFullExternalStorageRoot()
        } else {
            null
        }
        if (fullStorageRoot != null && seen.add(fullStorageRoot.absolutePath)) {
            result.add(fullStorageRoot to false)
        }
        val notesRoot = resolveVaultRoot(context)
        val notesInsideFullStorage = fullStorageRoot != null &&
            UnifiedKnowledgeIndexer.isPathInsideRoot(notesRoot.absolutePath, fullStorageRoot.absolutePath)
        if (!notesInsideFullStorage && seen.add(notesRoot.absolutePath)) {
            result.add(notesRoot to true)
        }
        for (folder in getIndexedFolders(context)) {
            if (!folder.exists() || !folder.isDirectory) continue
            val abs = folder.absolutePath
            if (fullStorageRoot != null && UnifiedKnowledgeIndexer.isPathInsideRoot(abs, fullStorageRoot.absolutePath)) {
                continue
            }
            if (seen.add(abs)) {
                result.add(folder to false)
            }
        }
        return result
    }
}
