package com.amresalehin.emregallery.ai.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import org.json.JSONObject
import java.io.File
import com.amresalehin.emregallery.ai.rag.*
import com.amresalehin.emregallery.notes.*

enum class VaultActionType(val wire: String) {
    SAVE_AS_NOTE("save_note"),
    APPEND_TO_DAILY("daily_note"),
    TAG_CITED_FILES("tag_files"),
    CREATE_CALENDAR_EVENT("calendar_event"),
    DRAFT_EMAIL("draft_email"),
    SHARE_TEXT("share_text");

    companion object {
        fun fromWire(value: String?): VaultActionType? =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) }
    }
}

data class VaultAssistantAction(
    val type: VaultActionType,
    val label: String,
    val payload: String = ""
)

data class VaultActionResult(
    val success: Boolean,
    val message: String,
    val createdFile: File? = null
)

/**
 * Actionable PKM tools callable from Vault Q&A / Workspace chats:
 * - Save an answer (with `[[wikilink]]` citations) as a new Markdown note in the Vault
 * - Append a Q&A synthesis to today's Daily Note
 * - Batch-tag cited local files via `.ts/` sidecars and immediately re-index them
 */
object VaultAssistantActions {

    private val ACTION_DIRECTIVE_REGEX = Regex(
        pattern = """\[ACTION:(SAVE_NOTE|DAILY_NOTE|TAG_FILES)(?:\|([^\]]*))?]""",
        option = RegexOption.IGNORE_CASE
    )

    /**
     * Strips optional `[ACTION:...]` directive tokens emitted by an LLM from [rawText]
     * and returns the clean display prose paired with structured [VaultAssistantAction]s.
     */
    fun parseActionsFromAnswer(rawText: String): Pair<String, List<VaultAssistantAction>> {
        if (rawText.isBlank()) return "" to emptyList()
        val actions = ArrayList<VaultAssistantAction>()
        val seenKeys = HashSet<String>()
        ACTION_DIRECTIVE_REGEX.findAll(rawText).forEach { match ->
            val kind = match.groupValues[1].uppercase()
            val payload = match.groupValues.getOrNull(2)?.trim().orEmpty()
            val action = when (kind) {
                "SAVE_NOTE" -> {
                    val title = payload.ifBlank { "Document Synthesis" }
                    VaultAssistantAction(
                        type = VaultActionType.SAVE_AS_NOTE,
                        label = "Save: ${title.take(28)}",
                        payload = title
                    )
                }
                "DAILY_NOTE" -> VaultAssistantAction(
                    type = VaultActionType.APPEND_TO_DAILY,
                    label = "Add to Daily Note",
                    payload = payload
                )
                "TAG_FILES" -> {
                    val cleanTags = payload
                        .split(',', ';')
                        .mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }
                        .distinct()
                    if (cleanTags.isNotEmpty()) {
                        VaultAssistantAction(
                            type = VaultActionType.TAG_CITED_FILES,
                            label = "Tag ${cleanTags.joinToString(", ") { "#$it" }}",
                            payload = cleanTags.joinToString(",")
                        )
                    } else null
                }
                else -> null
            }
            if (action != null) {
                val dedupKey = "${action.type.wire}:${action.payload.lowercase()}"
                if (seenKeys.add(dedupKey)) {
                    actions.add(action)
                }
            }
        }
        val cleanedText = ACTION_DIRECTIVE_REGEX
            .replace(rawText, "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        return cleanedText to actions
    }

    suspend fun saveAnswerAsNote(
        context: Context,
        question: String,
        answer: VaultQaAnswer,
        workspaceName: String? = null,
        customTitle: String? = null
    ): VaultActionResult {
        val appCtx = context.applicationContext
        val cleanQuestion = question.trim()
        val noteTitle = customTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: cleanQuestion.take(64).ifBlank { "Document Synthesis" }

        val tags = buildList {
            add("ai-synthesis")
            workspaceName
                ?.takeIf { it.isNotBlank() && !it.equals("All Storage", ignoreCase = true) }
                ?.let { TagSpacesSidecarCodec.sanitizeTagTitle(it) }
                ?.let { add(it) }
        }.distinct()

        val body = buildString {
            if (cleanQuestion.isNotEmpty()) {
                appendLine("## Question")
                appendLine(cleanQuestion)
                appendLine()
            }
            appendLine("## Answer")
            appendLine(answer.answerText.trim())
            if (answer.citations.isNotEmpty()) {
                appendLine()
                appendLine("## Sources")
                answer.citations.forEach { citation ->
                    val stem = citation.localPath
                        ?.let { File(it).nameWithoutExtension }
                        ?.takeIf { it.isNotBlank() }
                        ?: citation.title
                    val section = citation.sectionLabel
                        ?.takeIf { it.isNotBlank() }
                        ?.let { " ($it)" }
                        .orEmpty()
                    appendLine("- [[$stem]]$section")
                }
            }
        }.trim()

        return runCatching {
            val saved = KnowledgeVaultManager.saveMarkdownNote(
                context = appCtx,
                title = noteTitle,
                body = body,
                tags = tags
            )
            UnifiedKnowledgeIndexer.indexSingleFileAsync(appCtx, saved, isVaultRoot = true)
            KnowledgeLinkEvents.notifyChanged()
            VaultActionResult(
                success = true,
                message = "Saved note: ${saved.name}",
                createdFile = saved
            )
        }.getOrElse { err ->
            VaultActionResult(
                success = false,
                message = err.message ?: "Failed to save note"
            )
        }
    }

    suspend fun appendAnswerToDailyNote(
        context: Context,
        question: String,
        answer: VaultQaAnswer
    ): VaultActionResult {
        val appCtx = context.applicationContext
        val citationRefs = answer.citations
            .mapNotNull { c ->
                c.localPath?.let { File(it).nameWithoutExtension }?.takeIf { it.isNotBlank() }
                    ?: c.title.takeIf { it.isNotBlank() }
            }
            .distinct()
            .take(5)
            .joinToString(", ") { "[[$it]]" }

        val entry = buildString {
            val q = question.trim()
            if (q.isNotEmpty()) {
                append("**Q:** ").append(q).append("\n")
            }
            append(answer.answerText.trim())
            if (citationRefs.isNotEmpty()) {
                append("\nSources: ").append(citationRefs)
            }
        }

        return runCatching {
            val dailyFile = KnowledgeVaultManager.appendToDailyNote(
                context = appCtx,
                entryText = entry,
                tags = listOf("ai-synthesis")
            )
            UnifiedKnowledgeIndexer.indexSingleFileAsync(appCtx, dailyFile, isVaultRoot = true)
            KnowledgeLinkEvents.notifyChanged()
            VaultActionResult(
                success = true,
                message = "Added to Daily Note (${dailyFile.name})",
                createdFile = dailyFile
            )
        }.getOrElse { err ->
            VaultActionResult(
                success = false,
                message = err.message ?: "Failed to update Daily Note"
            )
        }
    }

    suspend fun tagCitedFiles(
        context: Context,
        citations: List<VaultQaCitation>,
        rawTags: Collection<String>
    ): VaultActionResult {
        val appCtx = context.applicationContext
        val cleanTags = rawTags
            .mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }
            .distinct()
        if (cleanTags.isEmpty()) {
            return VaultActionResult(success = false, message = "Enter at least one tag")
        }
        val files = citations
            .mapNotNull { it.localPath?.let { p -> File(p) } }
            .filter { it.exists() && it.isFile }
            .distinctBy { it.absolutePath }
        if (files.isEmpty()) {
            return VaultActionResult(success = false, message = "No local cited files to tag")
        }

        var updatedCount = 0
        for (file in files) {
            runCatching {
                val existing = TagSpacesSidecarCodec.readFileSidecar(file) ?: FileSidecarMeta()
                val mergedTags = (existing.tags.map { it.title } + cleanTags)
                    .distinctBy { it.lowercase() }
                    .map { SidecarTag(title = it) }
                TagSpacesSidecarCodec.writeFileSidecar(
                    targetFile = file,
                    meta = existing.copy(tags = mergedTags)
                )
                runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, file) }
                updatedCount++
            }
        }
        if (updatedCount > 0) {
            KnowledgeLinkEvents.notifyChanged()
        }
        return if (updatedCount > 0) {
            VaultActionResult(
                success = true,
                message = "Tagged $updatedCount cited ${if (updatedCount == 1) "file" else "files"} with ${cleanTags.joinToString(", ") { "#$it" }}"
            )
        } else {
            VaultActionResult(success = false, message = "Could not update sidecars for cited files")
        }
    }

    fun launchAndroidAction(
        context: Context,
        action: VaultAssistantAction
    ): VaultActionResult = runCatching {
        val json = runCatching { JSONObject(action.payload) }.getOrElse { JSONObject() }
        val intent = when (action.type) {
            VaultActionType.CREATE_CALENDAR_EVENT -> {
                Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(CalendarContract.Events.TITLE, json.optString("title").ifBlank { action.label })
                    val desc = json.optString("description")
                    if (desc.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, desc)
                    val loc = json.optString("location")
                    if (loc.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, loc)
                    val startMs = json.optLong("start_millis", 0L)
                    if (startMs > 0L) {
                        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
                        val endMs = json.optLong("end_millis", startMs + 3_600_000L)
                        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
                    }
                }
            }
            VaultActionType.DRAFT_EMAIL -> {
                val to = json.optString("to").trim()
                val subject = json.optString("subject").trim()
                val body = json.optString("body").trim()
                Intent(Intent.ACTION_SENDTO).apply {
                    data = Uri.parse("mailto:${Uri.encode(to)}")
                    if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
                    if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
                }
            }
            VaultActionType.SHARE_TEXT -> {
                val text = json.optString("text").ifBlank { action.payload }
                val title = json.optString("title").ifBlank { "Share" }
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                Intent.createChooser(sendIntent, title)
            }
            else -> return VaultActionResult(false, "Unsupported Android intent action")
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        VaultActionResult(success = true, message = "Opened: ${action.label}")
    }.getOrElse { err ->
        VaultActionResult(success = false, message = err.message ?: "No compatible app found")
    }
}
