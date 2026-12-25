package com.amresalehin.emregallery

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

object AskEmreIntent {
    const val ACTION_OPEN_ASK_EMRE = "com.amresalehin.emregallery.action.OPEN_ASK_EMRE"
    const val EXTRA_INITIAL_PROMPT = "com.amresalehin.emregallery.extra.ASK_EMRE_PROMPT"
    const val EXTRA_ATTACHMENT_URIS = "com.amresalehin.emregallery.extra.ASK_EMRE_ATTACHMENTS"
    const val EXTRA_THREAD_ID = "com.amresalehin.emregallery.extra.ASK_EMRE_THREAD_ID"
    const val EXTRA_AUTO_SEND = "com.amresalehin.emregallery.extra.ASK_EMRE_AUTO_SEND"

    fun create(
        context: Context,
        initialPrompt: String? = null,
        attachmentUris: List<Uri> = emptyList(),
        threadId: String? = null,
        autoSend: Boolean = false
    ): Intent = Intent(context, MainActivity::class.java).apply {
        action = ACTION_OPEN_ASK_EMRE
        initialPrompt?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_INITIAL_PROMPT, it) }
        if (attachmentUris.isNotEmpty()) {
            putStringArrayListExtra(
                EXTRA_ATTACHMENT_URIS,
                ArrayList(attachmentUris.map { it.toString() })
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        threadId?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_THREAD_ID, it) }
        if (autoSend) putExtra(EXTRA_AUTO_SEND, true)
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
    }

    fun parse(intent: Intent?, requestId: Long): AskEmreOpenRequest? {
        if (intent?.action != ACTION_OPEN_ASK_EMRE) return null
        val prompt = intent.getStringExtra(EXTRA_INITIAL_PROMPT)?.trim()?.takeIf { it.isNotEmpty() }
        val uris = intent.getStringArrayListExtra(EXTRA_ATTACHMENT_URIS)
            ?.mapNotNull { raw -> runCatching { Uri.parse(raw) }.getOrNull() }
            .orEmpty()
        val threadId = intent.getStringExtra(EXTRA_THREAD_ID)?.trim()?.takeIf { it.isNotEmpty() }
        val autoSend = intent.getBooleanExtra(EXTRA_AUTO_SEND, false)
        if (prompt == null && uris.isEmpty() && threadId == null) return null
        return AskEmreOpenRequest(
            requestId = requestId,
            initialPrompt = prompt,
            attachmentUris = uris,
            threadId = threadId,
            autoSend = autoSend
        )
    }

    fun clearExtras(intent: Intent) {
        intent.removeExtra(EXTRA_INITIAL_PROMPT)
        intent.removeExtra(EXTRA_ATTACHMENT_URIS)
        intent.removeExtra(EXTRA_THREAD_ID)
        intent.removeExtra(EXTRA_AUTO_SEND)
    }
}

data class AskEmreOpenRequest(
    val requestId: Long,
    val initialPrompt: String? = null,
    val attachmentUris: List<Uri> = emptyList(),
    val threadId: String? = null,
    val autoSend: Boolean = false
)

data class AskEmreSharePayload(
    val text: String? = null,
    val subject: String? = null,
    val uris: List<Uri> = emptyList()
) {
    val isEmpty: Boolean get() = text.isNullOrBlank() && uris.isEmpty()

    fun toInitialPrompt(): String? {
        val cleanText = text?.trim().orEmpty()
        val cleanSubject = subject?.trim().orEmpty()
        return when {
            cleanSubject.isNotEmpty() && cleanText.isNotEmpty() && !cleanText.contains(cleanSubject) ->
                "$cleanSubject\n\n$cleanText"
            cleanText.isNotEmpty() -> cleanText
            cleanSubject.isNotEmpty() && uris.isNotEmpty() -> cleanSubject
            else -> null
        }
    }

    companion object {
        const val MAX_ATTACHMENTS = 4

        fun fromIntent(intent: Intent?): AskEmreSharePayload {
            if (intent == null) return AskEmreSharePayload()
            val action = intent.action
            if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
                return AskEmreSharePayload()
            }

            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.takeIf { it.isNotEmpty() }
            val textExtra = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }
                ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: intent.clipData?.let { cd ->
                    (0 until cd.itemCount)
                        .mapNotNull { cd.getItemAt(it).text?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                        .joinToString("\n")
                        .takeIf { it.isNotEmpty() }
                }

            val uriSet = LinkedHashSet<Uri>()
            when (action) {
                Intent.ACTION_SEND -> {
                    val stream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(Intent.EXTRA_STREAM)
                    }
                    if (stream != null) uriSet.add(stream)
                }
                Intent.ACTION_SEND_MULTIPLE -> {
                    val streams = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                    }
                    streams?.filterNotNull()?.forEach { uriSet.add(it) }
                }
            }
            intent.clipData?.let { cd ->
                for (i in 0 until cd.itemCount) {
                    cd.getItemAt(i).uri?.let { uriSet.add(it) }
                }
            }

            return AskEmreSharePayload(
                text = textExtra,
                subject = subject,
                uris = uriSet.take(MAX_ATTACHMENTS)
            )
        }
    }
}
