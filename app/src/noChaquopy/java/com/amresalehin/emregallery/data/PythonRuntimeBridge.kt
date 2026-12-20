package com.amresalehin.emregallery.data

import android.content.Context

internal object PythonRuntimeBridge {
    fun start(context: Context): Boolean = false

    fun isStarted(): Boolean = false

    fun callGalleryDlRunner(attrName: String, vararg args: Any?): String {
        throw IllegalStateException("Chaquopy Python runtime is not packaged in this build.")
    }
}
