package com.amresalehin.emre.docviewer

import android.content.Context
import android.webkit.WebView

/**
 * WebView subclass exposing scroll metrics and [ZoomSurface] hooks for [DoubleTapZoom].
 */
internal class ScrollProbeWebView(context: Context) : WebView(context), ZoomSurface {
    fun verticalOffset(): Int = computeVerticalScrollOffset()
    fun verticalRange(): Int = computeVerticalScrollRange()
    fun verticalExtent(): Int = computeVerticalScrollExtent()

    override fun viewWidth(): Int = width
    override fun viewHeight(): Int = height
    override fun scrolledX(): Int = scrollX
    override fun scrolledY(): Int = scrollY
    override fun rangeX(): Int = computeHorizontalScrollRange()
    override fun rangeY(): Int = computeVerticalScrollRange()
}
