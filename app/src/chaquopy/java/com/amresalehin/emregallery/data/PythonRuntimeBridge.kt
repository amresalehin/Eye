package com.amresalehin.emregallery.data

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

    fun callGalleryDlRunner(attrName: String, vararg args: Any?): String {
        val py = Python.getInstance()
        val runner = py.getModule("gallery_dl_runner")
        return runner.callAttr(attrName, *args).toString()
    }
}
