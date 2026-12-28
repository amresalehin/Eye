package com.amresalehin.emregallery.gallery.locked

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import com.amresalehin.emregallery.AppNotifications
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import com.amresalehin.emregallery.core.catalog.MediaItem
import com.amresalehin.emregallery.core.media.VideoThumbnailExtractor

data class VaultLockResult(
    val lockedItems: List<MediaItem>,
    val pendingDeleteSourceUris: List<String> = emptyList()
)

data class VaultUnlockResult(
    val restoredUris: List<String>,
    val originalSourceUris: Set<String> = emptySet(),
    val restoredVaultUris: Set<String> = emptySet()
)

class LockedVaultManager(private val context: Context) {

    // Keep construction side-effect free: this manager is created from Compose on the
    // main thread, while directory creation belongs in the existing IO write paths.
    private val vaultDir: File = File(context.filesDir, "locked_vault")
    private val metaFile: File = File(vaultDir, "vault_metadata.json")

    private data class VaultRecord(
        val item: MediaItem,
        val originalRelativePath: String? = null,
        val originalUri: String? = null
    )

    companion object {
        private const val TAG = "LockedVaultManager"
        private val vaultMutex = Mutex()
        private val metaIoLock = Any()
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private const val THUMB_MAX_DIM = 420
        private const val THUMB_JPEG_QUALITY = 82
        private val VALID_RESTORE_ROOTS = setOf(
            Environment.DIRECTORY_DCIM,
            Environment.DIRECTORY_PICTURES,
            Environment.DIRECTORY_MOVIES,
            Environment.DIRECTORY_DOWNLOADS,
            Environment.DIRECTORY_DOCUMENTS
        )

        fun thumbnailFileFor(vaultFile: File, isVideo: Boolean = false): File =
            File(vaultFile.parentFile, if (isVideo) "${vaultFile.name}.vthumb.enc" else "${vaultFile.name}.thumb.enc")

        fun findThumbnailFileFor(vaultFile: File): File? =
            listOf(
                File(vaultFile.parentFile, "${vaultFile.name}.vthumb.enc"),
                File(vaultFile.parentFile, "${vaultFile.name}.thumb.enc")
            ).firstOrNull { it.isFile && it.length() > 0L }

        fun isVideoThumbFile(thumbFile: File?): Boolean =
            thumbFile?.name?.endsWith(".vthumb.enc") == true

        fun deleteThumbnailsFor(vaultFile: File) {
            runCatching { File(vaultFile.parentFile, "${vaultFile.name}.vthumb.enc").delete() }
            runCatching { File(vaultFile.parentFile, "${vaultFile.name}.thumb.enc").delete() }
        }
    }

    private fun ensureVaultDirectory(): Boolean =
        vaultDir.isDirectory || vaultDir.mkdirs()

    fun getVaultItems(): List<MediaItem> =
        readVaultRecords()
            .map { it.item }
            .sortedByDescending { if (it.dateTakenMillis > 0) it.dateTakenMillis else it.dateAddedSeconds * 1000L }

    fun isVaultFileVideo(vaultFile: File, uri: Uri? = null): Boolean {
        val targetPath = vaultFile.absolutePath
        val targetUriStr = uri?.toString()
        val match = readVaultRecords().firstOrNull { record ->
            val recUri = record.item.uri
            (targetUriStr != null && recUri == targetUriStr) ||
                (Uri.parse(recUri).path == targetPath)
        }?.item ?: return false
        return match.isVideo || match.mimeType?.startsWith("video/", ignoreCase = true) == true
    }

    private fun readVaultRecordsStrict(): List<VaultRecord> = readVaultRecords(strict = true)

    private fun readVaultRecords(strict: Boolean = false): List<VaultRecord> = synchronized(metaIoLock) {
        if (!metaFile.exists()) return@synchronized emptyList()
        try {
            // openDecryptedStream transparently handles both encrypted EMREV1 metadata and legacy plaintext JSON.
            val jsonStr = VaultCrypto.openDecryptedStream(metaFile).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val array = JSONArray(jsonStr)
            val list = mutableListOf<VaultRecord>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val uriStr = obj.getString("uri")
                val file = File(Uri.parse(uriStr).path ?: "")
                if (file.exists()) {
                    val originalPath = if (obj.has("originalRelativePath") && !obj.isNull("originalRelativePath")) {
                        obj.getString("originalRelativePath").takeIf { it.isNotBlank() && !it.equals("Locked", ignoreCase = true) }
                    } else null
                    val originalUri = if (obj.has("originalUri") && !obj.isNull("originalUri")) {
                        obj.getString("originalUri").takeIf { it.isNotBlank() }
                    } else null
                    list.add(
                        VaultRecord(
                            item = MediaItem(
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
                            ),
                            originalRelativePath = originalPath,
                            originalUri = originalUri
                        )
                    )
                }
            }
            list
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read vault metadata", e)
            if (strict) throw e
            emptyList()
        }
    }

    private fun saveVaultRecords(records: List<VaultRecord>) = synchronized(metaIoLock) {
        if (!ensureVaultDirectory()) {
            throw IllegalStateException("Could not create locked vault directory")
        }
        val array = JSONArray()
        for (record in records) {
            val item = record.item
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
                if (!record.originalRelativePath.isNullOrBlank()) {
                    put("originalRelativePath", record.originalRelativePath)
                }
                if (!record.originalUri.isNullOrBlank()) {
                    put("originalUri", record.originalUri)
                }
            }
            array.put(obj)
        }
        val jsonBytes = array.toString().toByteArray(Charsets.UTF_8)
        // Encrypt metadata at rest using Android Keystore AES-256-GCM (atomic tmp-file rename inside encryptToFile).
        VaultCrypto.encryptToFile(ByteArrayInputStream(jsonBytes), metaFile)
    }

    private suspend fun generateEncryptedThumbnail(srcUri: Uri, isVideo: Boolean, destThumbFile: File) {
        try {
            val bitmap: Bitmap? = if (isVideo) {
                VideoThumbnailExtractor.extract(
                    context = context,
                    uri = srcUri,
                    widthPx = THUMB_MAX_DIM,
                    heightPx = THUMB_MAX_DIM
                )
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(srcUri)?.use { input ->
                    BitmapFactory.decodeStream(input, null, bounds)
                }
                if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                    var sampleSize = 1
                    while (bounds.outWidth / sampleSize > THUMB_MAX_DIM * 2 || bounds.outHeight / sampleSize > THUMB_MAX_DIM * 2) {
                        sampleSize *= 2
                    }
                    val decodeOpts = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    context.contentResolver.openInputStream(srcUri)?.use { input ->
                        BitmapFactory.decodeStream(input, null, decodeOpts)
                    }
                } else null
            }
            if (bitmap != null) {
                try {
                    val baos = ByteArrayOutputStream()
                    if (bitmap.compress(Bitmap.CompressFormat.JPEG, THUMB_JPEG_QUALITY, baos)) {
                        VaultCrypto.encryptToFile(ByteArrayInputStream(baos.toByteArray()), destThumbFile)
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not generate encrypted vault thumbnail for $srcUri", e)
            runCatching { destThumbFile.delete() }
        }
    }

    private fun resolveRestoreRelativePath(originalRelativePath: String?, isVideo: Boolean): String {
        val defaultPrimary = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val fallback = "$defaultPrimary/Restored"
        val cleaned = originalRelativePath
            ?.trim()
            ?.trim('/')
            ?.replace('\\', '/')
            ?.takeIf { it.isNotBlank() && !it.equals("Locked", ignoreCase = true) && !it.contains("..") }
            ?: return fallback
        val firstSegment = cleaned.substringBefore('/')
        return if (firstSegment in VALID_RESTORE_ROOTS) cleaned else fallback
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
            val currentVaultRecords = readVaultRecordsStrict().toMutableList()
            val lockedList = mutableListOf<MediaItem>()
            val pendingDeleteSourceUris = mutableListOf<String>()
            val showNotif = items.size >= 3
            val openVaultIntent = if (showNotif) AppNotifications.createOpenLockedFolderPendingIntent(context) else null
            var lastNotifMs = 0L
            if (showNotif && openVaultIntent != null) {
                AppNotifications.showTaskProgressNotification(
                    context = context,
                    channelId = AppNotifications.CHANNEL_SYSTEM_TASKS,
                    notificationId = AppNotifications.VAULT_NOTIFICATION_ID,
                    title = "Vault",
                    detailText = "Locking · 0 / ${items.size}",
                    progressPercent = 0,
                    contentIntent = openVaultIntent
                )
            }

            for ((idx, item) in items.withIndex()) {
                var destFile: File? = null
                var thumbFile: File? = null
                var savedToMetadata = false
                try {
                    // Use an opaque random filename on disk so original names do not leak via filesystem listings.
                    val opaqueFile = File(vaultDir, "vault_${UUID.randomUUID()}.enc")
                    destFile = opaqueFile
                    val encryptedThumb = thumbnailFileFor(opaqueFile, item.isVideo)
                    thumbFile = encryptedThumb
                    val srcUri = Uri.parse(item.uri)

                    // Generate a compact encrypted thumbnail while the original MediaStore URI is still available.
                    generateEncryptedThumbnail(srcUri, item.isVideo, encryptedThumb)

                    // Encrypt stream into isolated vault file using Android Keystore AES-256-GCM
                    context.contentResolver.openInputStream(srcUri)?.use { input ->
                        VaultCrypto.encryptToFile(input, opaqueFile)
                    } ?: throw IllegalStateException("Could not open input stream for $srcUri")

                    if (opaqueFile.exists() && opaqueFile.length() > 0) {
                        val originalRelPath = item.relativePath
                            .takeIf { it.isNotBlank() && !it.equals("Locked", ignoreCase = true) }
                        val lockedItem = item.copy(
                            uri = Uri.fromFile(opaqueFile).toString(),
                            relativePath = "Locked",
                            sizeBytes = item.sizeBytes.takeIf { it > 0L } ?: opaqueFile.length()
                        )
                        val supersededRecords = currentVaultRecords.filter {
                            it.item.id == item.id || it.item.uri == lockedItem.uri
                        }
                        currentVaultRecords.removeAll { it.item.id == item.id || it.item.uri == lockedItem.uri }
                        currentVaultRecords.add(VaultRecord(lockedItem, originalRelPath, item.uri))

                        // Persist metadata BEFORE deleting the original or superseded files so process death never orphans files.
                        saveVaultRecords(currentVaultRecords)
                        savedToMetadata = true
                        for (superseded in supersededRecords) {
                            val supersededPath = Uri.parse(superseded.item.uri).path
                            if (!supersededPath.isNullOrBlank()) {
                                val supersededFile = File(supersededPath)
                                if (supersededFile.absolutePath != opaqueFile.absolutePath) {
                                    runCatching { supersededFile.delete() }
                                    deleteThumbnailsFor(supersededFile)
                                }
                            }
                        }
                        lockedList.add(lockedItem)

                        // Remove original from device mainline storage; if Scoped Storage requires
                        // user confirmation, record the URI so the caller can launch createDeleteRequest.
                        val deleted = if (srcUri.scheme.equals("file", ignoreCase = true)) {
                            runCatching {
                                srcUri.path?.let { File(it).let { f -> !f.exists() || f.delete() } } ?: false
                            }.getOrDefault(false)
                        } else {
                            runCatching {
                                context.contentResolver.delete(srcUri, null, null) > 0
                            }.getOrDefault(false)
                        }
                        if (!deleted && srcUri.scheme.equals("content", ignoreCase = true)) {
                            pendingDeleteSourceUris.add(item.uri)
                        }
                    }
                } catch (e: CancellationException) {
                    if (!savedToMetadata) {
                        runCatching { destFile?.delete() }
                        runCatching { thumbFile?.delete() }
                    }
                    if (showNotif) AppNotifications.safeCancel(context, AppNotifications.VAULT_NOTIFICATION_ID)
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to lock item id=${item.id}", e)
                    if (!savedToMetadata) {
                        runCatching { destFile?.delete() }
                        runCatching { thumbFile?.delete() }
                    }
                }
                if (showNotif && openVaultIntent != null) {
                    val done = idx + 1
                    val now = SystemClock.elapsedRealtime()
                    if (done == items.size || now - lastNotifMs >= 450L) {
                        lastNotifMs = now
                        val pct = ((done * 100) / items.size).coerceIn(0, 100)
                        AppNotifications.showTaskProgressNotification(
                            context = context,
                            channelId = AppNotifications.CHANNEL_SYSTEM_TASKS,
                            notificationId = AppNotifications.VAULT_NOTIFICATION_ID,
                            title = "Vault",
                            detailText = "Locking · $done / ${items.size}",
                            progressPercent = pct,
                            contentIntent = openVaultIntent
                        )
                    }
                }
            }

            if (showNotif && openVaultIntent != null) {
                AppNotifications.showTaskResultNotification(
                    context = context,
                    channelId = AppNotifications.CHANNEL_SYSTEM_TASKS,
                    notificationId = AppNotifications.VAULT_NOTIFICATION_ID,
                    title = "Vault",
                    detailText = "Locked ${lockedList.size} items",
                    contentIntent = openVaultIntent
                )
            }
            VaultLockResult(lockedList, pendingDeleteSourceUris)
        }
    }

    /**
     * Restores media items back from locked vault to mainline storage
     */
    suspend fun unlockItems(items: List<MediaItem>): List<String> =
        unlockItemsDetailed(items).restoredUris

    suspend fun unlockItemsDetailed(items: List<MediaItem>): VaultUnlockResult = withContext(Dispatchers.IO) {
        vaultMutex.withLock {
            val currentVaultRecords = readVaultRecordsStrict().toMutableList()
            val restoredUris = mutableListOf<String>()
            val originalSourceUris = mutableSetOf<String>()
            val restoredVaultUris = mutableSetOf<String>()
            val showNotif = items.size >= 3
            val openVaultIntent = if (showNotif) AppNotifications.createOpenLockedFolderPendingIntent(context) else null
            var lastNotifMs = 0L
            if (showNotif && openVaultIntent != null) {
                AppNotifications.showTaskProgressNotification(
                    context = context,
                    channelId = AppNotifications.CHANNEL_SYSTEM_TASKS,
                    notificationId = AppNotifications.VAULT_NOTIFICATION_ID,
                    title = "Vault",
                    detailText = "Unlocking · 0 / ${items.size}",
                    progressPercent = 0,
                    contentIntent = openVaultIntent
                )
            }

            for ((idx, item) in items.withIndex()) {
                var insertedUri: Uri? = null
                try {
                    val srcFile = File(Uri.parse(item.uri).path ?: "")
                    if (!srcFile.exists()) continue

                    val matchingRecord = currentVaultRecords.firstOrNull {
                        it.item.uri == item.uri || it.item.id == item.id
                    }
                    val restorePath = resolveRestoreRelativePath(matchingRecord?.originalRelativePath, item.isVideo)

                    val collection = if (item.isVideo) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }

                    val cv = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                        put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType ?: if (item.isVideo) "video/mp4" else "image/jpeg")
                        if (item.dateTakenMillis > 0L) {
                            put(MediaStore.MediaColumns.DATE_TAKEN, item.dateTakenMillis)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put(MediaStore.MediaColumns.RELATIVE_PATH, restorePath)
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                    }

                    insertedUri = context.contentResolver.insert(collection, cv)
                    if (insertedUri != null) {
                        var bytesCopied = 0L
                        VaultCrypto.openDecryptedStream(srcFile).use { input ->
                            context.contentResolver.openOutputStream(insertedUri)?.use { output ->
                                bytesCopied = input.copyTo(output, COPY_BUFFER_BYTES)
                            } ?: throw IllegalStateException("Could not open MediaStore output stream")
                        }
                        if (bytesCopied > 0L) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                cv.clear()
                                cv.put(MediaStore.MediaColumns.IS_PENDING, 0)
                                context.contentResolver.update(insertedUri, cv, null, null)
                            }
                            currentVaultRecords.removeAll { it.item.uri == item.uri || it.item.id == item.id }
                            saveVaultRecords(currentVaultRecords)
                            runCatching { srcFile.delete() }
                            deleteThumbnailsFor(srcFile)
                            restoredUris.add(insertedUri.toString())
                            restoredVaultUris.add(item.uri)
                            matchingRecord?.originalUri?.takeIf { it.isNotBlank() }?.let { originalSourceUris.add(it) }
                        } else {
                            runCatching { context.contentResolver.delete(insertedUri, null, null) }
                        }
                    }
                } catch (e: CancellationException) {
                    runCatching { insertedUri?.let { context.contentResolver.delete(it, null, null) } }
                    if (showNotif) AppNotifications.safeCancel(context, AppNotifications.VAULT_NOTIFICATION_ID)
                    throw e
                } catch (e: Exception) {
                    // Delete any partial/unauthenticated IS_PENDING MediaStore row left behind when GCM fails.
                    runCatching { insertedUri?.let { context.contentResolver.delete(it, null, null) } }
                    Log.e(TAG, "Failed to unlock item id=${item.id}", e)
                }
                if (showNotif && openVaultIntent != null) {
                    val done = idx + 1
                    val now = SystemClock.elapsedRealtime()
                    if (done == items.size || now - lastNotifMs >= 450L) {
                        lastNotifMs = now
                        val pct = ((done * 100) / items.size).coerceIn(0, 100)
                        AppNotifications.showTaskProgressNotification(
                            context = context,
                            channelId = AppNotifications.CHANNEL_SYSTEM_TASKS,
                            notificationId = AppNotifications.VAULT_NOTIFICATION_ID,
                            title = "Vault",
                            detailText = "Unlocking · $done / ${items.size}",
                            progressPercent = pct,
                            contentIntent = openVaultIntent
                        )
                    }
                }
            }

            if (showNotif && openVaultIntent != null) {
                AppNotifications.showTaskResultNotification(
                    context = context,
                    channelId = AppNotifications.CHANNEL_SYSTEM_TASKS,
                    notificationId = AppNotifications.VAULT_NOTIFICATION_ID,
                    title = "Vault",
                    detailText = "Unlocked ${restoredUris.size} items",
                    contentIntent = openVaultIntent
                )
            }
            VaultUnlockResult(
                restoredUris = restoredUris,
                originalSourceUris = originalSourceUris,
                restoredVaultUris = restoredVaultUris
            )
        }
    }

    /**
     * Permanently deletes items from the locked vault
     */
    suspend fun deletePermanently(items: List<MediaItem>) = withContext(Dispatchers.IO) {
        vaultMutex.withLock {
            val currentVaultRecords = readVaultRecordsStrict().toMutableList()
            for (item in items) {
                try {
                    val file = File(Uri.parse(item.uri).path ?: "")
                    if (file.exists()) file.delete()
                    deleteThumbnailsFor(file)
                    currentVaultRecords.removeAll { it.item.uri == item.uri || it.item.id == item.id }
                    saveVaultRecords(currentVaultRecords)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to permanently delete vault item id=${item.id}", e)
                }
            }
        }
    }
}
