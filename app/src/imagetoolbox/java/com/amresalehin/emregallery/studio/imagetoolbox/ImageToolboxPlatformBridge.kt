package com.amresalehin.emregallery.studio.imagetoolbox

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.t8rin.imagetoolbox.app.presentation.AppActivity
import com.t8rin.imagetoolbox.app.presentation.components.ImageToolboxEmbeddedHost
import com.t8rin.imagetoolbox.core.ui.utils.ComposeApplication

/**
 * Host Application base class used when full upstream T8RIN/ImageToolbox is bundled.
 * Extends ImageToolbox's ComposeApplication so AppActivity's ComposeActivity host
 * resolves settings & runtime setup seamlessly inside Emre Gallery's single process.
 */
abstract class GalleryApplicationHostBase : ComposeApplication() {
    override fun runSetup() {
        ImageToolboxEmbeddedHost.runSetup(this)
    }
}

/**
 * Active platform bridge wired directly to the bundled upstream T8RIN/ImageToolbox
 * AppActivity (all 70+ feature modules).
 */
object ImageToolboxPlatformBridge {
    const val isBundled: Boolean = true

    fun initialize(application: GalleryApplicationHostBase) {
        application.runSetup()
    }

    fun openHub(context: Context): Boolean {
        val intent = Intent(context, AppActivity::class.java).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openSingleEdit(context: Context, uri: Uri): Boolean {
        val intent = Intent(Intent.ACTION_EDIT).apply {
            setClass(context, AppActivity::class.java)
            setDataAndType(uri, "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, "image", uri)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openBatchEdit(context: Context, uris: List<Uri>): Boolean {
        if (uris.isEmpty()) return false
        val uriList = ArrayList(uris)
        val clip = ClipData.newUri(context.contentResolver, "images", uriList.first()).apply {
            for (i in 1 until uriList.size) {
                addItem(ClipData.Item(uriList[i]))
            }
        }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            setClass(context, AppActivity::class.java)
            type = "image/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uriList)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = clip
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
