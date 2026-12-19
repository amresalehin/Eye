package com.amresalehin.emregallery.capcraft

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.artcraftandroid.capcraft.CapCraftRuntime
import io.github.artcraftandroid.capcraft.MainActivity as CapCraftActivity

/**
 * Active platform bridge wired directly to the bundled upstream bearcraft-studios/capcraft-android
 * video editor activity and Rust/FFmpeg/sherpa-onnx runtime.
 */
object CapCraftPlatformBridge {
    const val isBundled: Boolean = true

    fun onTrimMemory(level: Int) {
        CapCraftRuntime.onTrimMemory(level)
    }

    fun openHub(context: Context): Boolean {
        val intent = Intent(context, CapCraftActivity::class.java).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openMedia(context: Context, uris: List<Uri>, mimeType: String = "video/*"): Boolean {
        if (uris.isEmpty()) return openHub(context)
        val intent = if (uris.size == 1) {
            val single = uris.first()
            Intent(Intent.ACTION_SEND).apply {
                setClass(context, CapCraftActivity::class.java)
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, single)
                clipData = ClipData.newUri(context.contentResolver, "media", single)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            val list = ArrayList(uris)
            val clip = ClipData.newUri(context.contentResolver, "media", list.first()).apply {
                for (i in 1 until list.size) {
                    addItem(ClipData.Item(list[i]))
                }
            }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                setClass(context, CapCraftActivity::class.java)
                type = mimeType
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, list)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
