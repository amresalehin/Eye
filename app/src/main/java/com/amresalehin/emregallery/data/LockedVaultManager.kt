package com.amresalehin.emregallery.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class VaultLockResult(
    val lockedItems: List<MediaItem>,
    val pendingDeleteSourceUris: List<String> = emptyList()
)

class LockedVaultManager(private val context: Context) {

    // Keep construction side-effect free: this manager is created from Compose on the
    // main thread, while directory creation belongs in the existing IO write paths.
    private val vaultDir: File = File(context.filesDir, "locked_vault")
    private val metaFile: File = File(vaultDir, "vault_metadata.json")
    private val vaultMutex = Mutex()
    private val metaIoLock = Any()

    companion object {
        private val SAFE_NAME_REGEX = "[^a-zA-Z0-9._-]".toRegex()
        private const val COPY_BUFFER_BYTES = 64 * 1024
    }

    private fun ensureVaultDirectory(): Boolean =
        vaultDir.isDirectory || vaultDir.mkdirs()

    fun getVaultItems(): List<MediaItem> = synchronized(metaIoLock) {
        if (!metaFile.exists()) return@synchronized emptyList()
        try {
            val jsonStr = metaFile.readText()
            val array = JSONArray(jsonStr)
            val list = mutableListOf<MediaItem>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val uriStr = obj.getString("uri")
                val file = File(Uri.parse(uriStr).path ?: "")
                if (file.exists()) {
                    list.add(
                        MediaItem(
                            id = obj.getLong("id"),
                            uri = uriStr,
                            name = obj.getString("name"),
                            mimeType = if (obj.has("mimeType") && !obj.isNull("mimeType")) obj.getString("mimeType") else null,
                            dateAddedSeconds = obj.optLong("dateAddedSeconds", System.currentTimeMillis() / 1000L),
                            dateTakenMillis = obj.optLong("dateTakenMillis", 0L),
                            sizeBytes = file.length(),
                            width = obj.optInt("width", 0),
                            height = obj.optInt("height", 0),
                            relativePath = "Locked",
                            isVideo = obj.optBoolean("isVideo", false),
                            durationMillis = obj.optLong("durationMillis", 0L),
                            isTrashed = false
                        )
                    )
                }
            }
            list.sortedByDescending { if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveVaultItems(items: List<MediaItem>) = synchronized(metaIoLock) {
        if (!ensureVaultDirectory()) return@synchronized
        val array = JSONArray()
        for (item in items) {
            val obj = JSONObject().apply {
                put("id", item.id)
                put("uri", item.uri)
                put("name", item.name)
                put("mimeType", item.mimeType)
                put("dateAddedSeconds", item.dateAddedSeconds)
                put("dateTakenMillis", item.dateTakenMillis)
                put("width", item.width)
                put("height", item.height)
                put("isVideo", item.isVideo)
                put("durationMillis", item.durationMillis)
            }
            array.put(obj)
        }
        val tmpFile = File(vaultDir, "vault_metadata.json.tmp")
        tmpFile.writeText(array.toString())
        if (!tmpFile.renameTo(metaFile)) {
            metaFile.delete()
            if (!tmpFile.renameTo(metaFile)) {
                tmpFile.copyTo(metaFile, overwrite = true)
                tmpFile.delete()
            }
        }
    }

    /**
     * Copies media from mainline storage into app-private locked vault
     * and deletes the original file from mainline storage (MediaStore).
     */
    suspend fun lockItems(items: List<MediaItem>): List<MediaItem> =
        lockItemsDetailed(items).lockedItems

    suspend fun lockItemsDetailed(items: List<MediaItem>): VaultLockResult = withContext(Dispatchers.IO) {
        vaultMutex.withLock {
        if (!ensureVaultDirectory()) return@withLock VaultLockResult(emptyList())
        val currentVaultItems = getVaultItems().toMutableList()
        val lockedList = mutableListOf<MediaItem>()
        val pendingDeleteSourceUris = mutableListOf<String>()

        for (item in items) {
            try {
                val safeName = item.name.replace(SAFE_NAME_REGEX, "_")
                val destFile = File(vaultDir, "vault_${item.id}_$safeName")
                val srcUri = Uri.parse(item.uri)

                // Encrypt stream into isolated vault file using Android Keystore AES-256-GCM
                context.contentResolver.openInputStream(srcUri)?.use { input ->
                    VaultCrypto.encryptToFile(input, destFile)
                }

                if (destFile.exists() && destFile.length() > 0) {
                    val lockedItem = item.copy(
                        uri = Uri.fromFile(destFile).toString(),
                        relativePath = "Locked",
                        sizeBytes = item.sizeBytes.takeIf { it > 0L } ?: destFile.length()
                    )
                    currentVaultItems.removeAll { it.id == item.id || it.uri == lockedItem.uri }
                    currentVaultItems.add(lockedItem)
                    lockedList.add(lockedItem)

                    // Remove original from device mainline storage; if Scoped Storage requires
                    // user confirmation, record the URI so the caller can launch createDeleteRequest.
                    val deleted = runCatching {
                        context.contentResolver.delete(srcUri, null, null) > 0
                    }.getOrDefault(false)
                    if (!deleted && srcUri.scheme.equals("content", ignoreCase = true)) {
                        pendingDeleteSourceUris.add(item.uri)
                    }
                }
            } catch (_: Exception) {
            }
        }

        saveVaultItems(currentVaultItems)
        VaultLockResult(lockedList, pendingDeleteSourceUris)
        }
    }

    /**
     * Restores media items back from locked vault to mainline storage
     */
    suspend fun unlockItems(items: List<MediaItem>): List<String> = withContext(Dispatchers.IO) {
        vaultMutex.withLock {
        val currentVaultItems = getVaultItems().toMutableList()
        val restoredUris = mutableListOf<String>()

        for (item in items) {
            try {
                val srcFile = File(Uri.parse(item.uri).path ?: "")
                if (!srcFile.exists()) continue

                val collection = if (item.isVideo) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val targetPrimaryDir = if (item.isVideo) {
                    Environment.DIRECTORY_MOVIES
                } else {
                    Environment.DIRECTORY_PICTURES
                }

                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType ?: if (item.isVideo) "video/mp4" else "image/jpeg")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "$targetPrimaryDir/Restored")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                }

                val insertedUri = context.contentResolver.insert(collection, cv)
                if (insertedUri != null) {
                    var bytesCopied = 0L
                    VaultCrypto.openDecryptedStream(srcFile).use { input ->
                        context.contentResolver.openOutputStream(insertedUri)?.use { output ->
                            bytesCopied = input.copyTo(output, COPY_BUFFER_BYTES)
                        }
                    }
                    if (bytesCopied > 0L) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            cv.clear()
                            cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
                            context.contentResolver.update(insertedUri, cv, null, null)
                        }
                        srcFile.delete()
                        currentVaultItems.removeAll { it.uri == item.uri || it.id == item.id }
                        restoredUris.add(insertedUri.toString())
                    } else {
                        runCatching { context.contentResolver.delete(insertedUri, null, null) }
                    }
                }
            } catch (_: Exception) {
            }
        }

        saveVaultItems(currentVaultItems)
        restoredUris
        }
    }

    /**
     * Permanently deletes items from the locked vault
     */
    suspend fun deletePermanently(items: List<MediaItem>) = withContext(Dispatchers.IO) {
        vaultMutex.withLock {
        val currentVaultItems = getVaultItems().toMutableList()
        for (item in items) {
            try {
                val file = File(Uri.parse(item.uri).path ?: "")
                if (file.exists()) file.delete()
                currentVaultItems.removeAll { it.uri == item.uri || it.id == item.id }
            } catch (_: Exception) {
            }
        }
        saveVaultItems(currentVaultItems)
        }
    }
}
