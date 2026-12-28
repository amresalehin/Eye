package com.amresalehin.emregallery.files.explorer

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.amresalehin.emregallery.core.catalog.MediaItem
import java.io.File

/**
 * Android platform bridge for opening files with system apps / APK installer,
 * sharing via FileProvider intents, converting entries to MediaItem, and triggering MediaScanner.
 */
object FileSystemIntentsBridge {

    fun toMediaItem(entry: FileEntry): MediaItem {
        val file = File(entry.path)
        val uri = Uri.fromFile(file).toString()
        val modifiedSec = (entry.lastModifiedMillis / 1000L).coerceAtLeast(0L)
        return MediaItem(
            id = entry.path.hashCode().toLong(),
            uri = uri,
            name = entry.name,
            mimeType = entry.mimeType,
            dateAddedSeconds = modifiedSec,
            dateTakenMillis = entry.lastModifiedMillis,
            sizeBytes = entry.sizeBytes,
            width = 0,
            height = 0,
            relativePath = file.parent ?: "",
            isVideo = entry.isVideo,
            dateModifiedSeconds = modifiedSec
        )
    }

    fun openWithSystemApp(context: Context, entry: FileEntry): Boolean {
        return runCatching {
            val file = File(entry.path)
            if (!file.exists() || !file.isFile) return false
            val contentUri = FileExplorerHardening.safeGetShareableUri(context, file) ?: return false
            val isApk = entry.extension.equals("apk", ignoreCase = true) ||
                entry.mimeType.equals("application/vnd.android.package-archive", ignoreCase = true)
            if (isApk) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    !context.packageManager.canRequestPackageInstalls()
                ) {
                    val settingsIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(settingsIntent)
                    return true
                }
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "application/vnd.android.package-archive")
                    clipData = ClipData.newRawUri(entry.name, contentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
                return true
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, entry.mimeType.ifBlank { "*/*" })
                clipData = ClipData.newRawUri(entry.name, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open ${entry.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    fun shareFiles(context: Context, entries: List<FileEntry>): Boolean {
        val files = entries.filter { !it.isDirectory }.map { File(it.path) }.filter { it.exists() }
        if (files.isEmpty()) return false
        return runCatching {
            if (files.size == 1) {
                val uri = FileExplorerHardening.safeGetShareableUri(context, files.first()) ?: return false
                val mime = entries.firstOrNull { !it.isDirectory }?.mimeType ?: "*/*"
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(files.first().name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(intent, "Share ${files.first().name}")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } else {
                val uris = ArrayList<Uri>(files.size)
                files.forEach { file ->
                    FileExplorerHardening.safeGetShareableUri(context, file)?.let { uris.add(it) }
                }
                if (uris.isEmpty()) return false
                val clip = ClipData.newRawUri("Shared files", uris.first()).apply {
                    for (i in 1 until uris.size) {
                        addItem(ClipData.Item(uris[i]))
                    }
                }
                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    clipData = clip
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(
                    Intent.createChooser(intent, "Share ${uris.size} files")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            true
        }.getOrDefault(false)
    }

    fun notifyMediaScanner(context: Context, paths: List<String>) {
        if (paths.isEmpty()) return
        runCatching {
            MediaScannerConnection.scanFile(context.applicationContext, paths.toTypedArray(), null, null)
        }
    }
}
