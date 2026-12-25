package com.amresalehin.emregallery.assist

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

internal object AssistSessionSnapshotStore {
    val latestScreenshotBase64 = AtomicReference<String?>(null)
    val latestWebUri = AtomicReference<String?>(null)

    fun clear() {
        latestScreenshotBase64.set(null)
        latestWebUri.set(null)
    }
}

class EmreVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {

    private var overlayLaunched = false

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        AssistSessionSnapshotStore.clear()
        overlayLaunched = false
    }

    override fun onHandleAssist(
        data: Bundle?,
        structure: AssistStructure?,
        content: AssistContent?
    ) {
        super.onHandleAssist(data, structure, content)
        content?.webUri?.toString()?.takeIf { it.isNotBlank() }?.let {
            AssistSessionSnapshotStore.latestWebUri.set(it)
        }
        launchOverlayOnce()
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        if (screenshot != null) {
            runCatching {
                val maxDim = 1024
                val scale = minOf(1f, maxDim.toFloat() / maxOf(screenshot.width, screenshot.height).coerceAtLeast(1))
                val scaled = if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        screenshot,
                        (screenshot.width * scale).toInt().coerceAtLeast(1),
                        (screenshot.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                } else {
                    screenshot
                }
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                if (scaled !== screenshot) scaled.recycle()
                AssistSessionSnapshotStore.latestScreenshotBase64.set(
                    Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                )
            }
        }
        launchOverlayOnce()
    }

    private fun launchOverlayOnce() {
        if (overlayLaunched) return
        overlayLaunched = true
        val intent = Intent(context, EmreAssistOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { context.startActivity(intent) }
        finish()
    }
}
