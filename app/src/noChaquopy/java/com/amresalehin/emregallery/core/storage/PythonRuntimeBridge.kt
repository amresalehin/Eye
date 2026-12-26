package com.amresalehin.emregallery.core.storage

import android.content.Context

internal object PythonRuntimeBridge {
    fun start(context: Context): Boolean = false

    fun isStarted(): Boolean = false

    fun callModule(moduleName: String, attrName: String, vararg args: Any?): String {
        throw IllegalStateException("Chaquopy Python runtime is not packaged in this build.")
    }

    fun callGalleryDlRunner(attrName: String, vararg args: Any?): String =
        callModule("gallery_dl_runner", attrName, *args)
}
