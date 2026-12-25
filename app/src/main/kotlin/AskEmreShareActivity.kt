package com.amresalehin.emregallery

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity

/**
 * Lightweight Share-to-Chat trampoline registered separately from [ShareReceiverActivity]
 * so users can share text, URLs, images, PDFs, or Office docs directly into Ask Emre.
 */
class AskEmreShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val payload = AskEmreSharePayload.fromIntent(intent)
        if (payload.isEmpty) {
            Toast.makeText(this, "Nothing to share to Ask Emre", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val staged = LaunchState.stageAskEmreRequest(
            initialPrompt = payload.toInitialPrompt(),
            attachmentUris = payload.uris
        )
        val launch = AskEmreIntent.create(
            context = this,
            initialPrompt = staged.initialPrompt,
            attachmentUris = staged.attachmentUris
        ).apply {
            // Preserve read grant for content:// URIs forwarded to MainActivity
            if (payload.uris.isNotEmpty() && intent.clipData != null) {
                clipData = intent.clipData
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        startActivity(launch)
        finish()
    }
}
