package com.amresalehin.emregallery.core.storage

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

internal object PythonRuntimeBridge {
    fun start(context: Context): Boolean {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
        return Python.isStarted()
    }

    fun isStarted(): Boolean = Python.isStarted()

    fun callModule(moduleName: String, attrName: String, vararg args: Any?): String {
        val py = Python.getInstance()
        val module = py.getModule(moduleName)
        return module.callAttr(attrName, *args).toString()
    }

    fun callGalleryDlRunner(attrName: String, vararg args: Any?): String =
        callModule("gallery_dl_runner", attrName, *args)
}
