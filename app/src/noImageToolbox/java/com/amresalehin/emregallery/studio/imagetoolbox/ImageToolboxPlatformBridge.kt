package com.amresalehin.emregallery.studio.imagetoolbox

import android.app.Application
import android.content.Context
import android.net.Uri
import android.widget.Toast

/**
 * Fallback Application base class used when -PenableImageToolbox=false (e.g. fast
 * unit-test builds without third_party/ImageToolbox checked out).
 */
abstract class GalleryApplicationHostBase : Application()

/**
 * Fallback bridge compiled when third_party/ImageToolbox is excluded from the build.
 */
object ImageToolboxPlatformBridge {
    const val isBundled: Boolean = false

    fun initialize(@Suppress("UNUSED_PARAMETER") application: GalleryApplicationHostBase) = Unit

    fun openHub(context: Context): Boolean {
        notifyUnbundled(context)
        return false
    }

    fun openSingleEdit(context: Context, @Suppress("UNUSED_PARAMETER") uri: Uri): Boolean {
        notifyUnbundled(context)
        return false
    }

    fun openBatchEdit(context: Context, @Suppress("UNUSED_PARAMETER") uris: List<Uri>): Boolean {
        notifyUnbundled(context)
        return false
    }

    private fun notifyUnbundled(context: Context) {
        Toast.makeText(
            context,
            "Image Toolbox module is not bundled in this build (run scripts/prepare_imagetoolbox.sh).",
            Toast.LENGTH_LONG
        ).show()
    }
}
