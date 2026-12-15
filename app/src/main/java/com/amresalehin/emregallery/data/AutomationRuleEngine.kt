package com.amresalehin.emregallery.data

import android.content.Context
import com.amresalehin.emregallery.asr.TranscriptStore
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.FaceClusterStore
import com.amresalehin.emregallery.ocr.OcrResultStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

enum class RuleConditionType(val label: String) {
    OCR_CONTAINS("OCR text contains"),
    TRANSCRIPT_CONTAINS("Speech transcript contains"),
    FILENAME_OR_FOLDER("Filename or folder contains"),
    IS_SCREENSHOT("Item is a Screenshot"),
    IS_VIDEO("Item is a Video"),
    PERSON_NAME("Contains Person")
}

enum class RuleActionType(val label: String) {
    ADD_TAG("Add Tag"),
    ARCHIVE("Move to Archive"),
    FAVOURITE("Mark as Favourite")
}

data class AutomationRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val conditionType: RuleConditionType,
    val conditionValue: String = "",
    val actionType: RuleActionType,
    val actionValue: String = "" // e.g., tag name for ADD_TAG
)

data class AutomationRunSummary(
    val rulesEvaluated: Int,
    val itemsMatched: Int,
    val actionsApplied: Int
)

object AutomationRuleEvents {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1L
    }
}

/**
 * Local rule-based auto-tagging and inbox routing engine.
 * Evaluates user-defined rules against OCR text, transcripts, filenames/folders,
 * media types, and detected people, applying tags/archive/favourite actions locally.
 */
object AutomationRuleEngine {
    private const val PREFS_NAME = "eye_automation_rules_prefs"
    private const val KEY_RULES = "rules_json"
    private const val KEY_SEEDED = "rules_seeded_v1"

    private val STARTER_RULES = listOf(
        AutomationRule(
            id = "rule_receipts",
            name = "Auto-tag Receipts & Invoices",
            enabled = true,
            conditionType = RuleConditionType.OCR_CONTAINS,
            conditionValue = "invoice,receipt,total,subtotal,tax",
            actionType = RuleActionType.ADD_TAG,
            actionValue = "finance/receipts"
        ),
        AutomationRule(
            id = "rule_screenshots",
            name = "Tag Screenshots",
            enabled = false,
            conditionType = RuleConditionType.IS_SCREENSHOT,
            conditionValue = "",
            actionType = RuleActionType.ADD_TAG,
            actionValue = "screenshots"
        )
    )

    fun loadRules(context: Context): List<AutomationRule> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_SEEDED, false)) {
            saveRules(context, STARTER_RULES)
            prefs.edit().putBoolean(KEY_SEEDED, true).apply()
            return STARTER_RULES
        }
        val raw = prefs.getString(KEY_RULES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cond = RuleConditionType.entries.firstOrNull { it.name == o.optString("cond") } ?: continue
                    val act = RuleActionType.entries.firstOrNull { it.name == o.optString("act") } ?: continue
                    add(
                        AutomationRule(
                            id = o.optString("id", UUID.randomUUID().toString().take(8)),
                            name = o.optString("name", "Rule"),
                            enabled = o.optBoolean("enabled", true),
                            conditionType = cond,
                            conditionValue = o.optString("condVal", ""),
                            actionType = act,
                            actionValue = o.optString("actVal", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun addRule(context: Context, rule: AutomationRule) {
        val list = loadRules(context).toMutableList()
        list.add(0, rule)
        saveRules(context, list)
    }

    fun toggleRule(context: Context, ruleId: String, enabled: Boolean) {
        val list = loadRules(context).map { if (it.id == ruleId) it.copy(enabled = enabled) else it }
        saveRules(context, list)
    }

    fun deleteRule(context: Context, ruleId: String) {
        val list = loadRules(context).filterNot { it.id == ruleId }
        saveRules(context, list)
    }

    private fun saveRules(context: Context, rules: List<AutomationRule>) {
        val arr = JSONArray()
        for (r in rules) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("name", r.name)
                    put("enabled", r.enabled)
                    put("cond", r.conditionType.name)
                    put("condVal", r.conditionValue)
                    put("act", r.actionType.name)
                    put("actVal", r.actionValue)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RULES, arr.toString())
            .apply()
        AutomationRuleEvents.notifyChanged()
    }

    suspend fun runAllEnabledRules(
        context: Context,
        media: List<MediaItem>,
        onAddTag: (uri: String, tag: String) -> Unit,
        onArchive: (uri: String) -> Unit,
        onFavourite: (uri: String) -> Unit
    ): AutomationRunSummary = withContext(Dispatchers.IO) {
        val rules = loadRules(context).filter { it.enabled }
        if (rules.isEmpty() || media.isEmpty()) {
            return@withContext AutomationRunSummary(0, 0, 0)
        }

        val ocrStore = OcrResultStore.get(context)
        val transcriptStore = TranscriptStore.getInstance(context)
        val faceStore = FaceClusterStore(context)
        val needsFaces = rules.any { it.conditionType == RuleConditionType.PERSON_NAME }
        val peopleByName = if (needsFaces) {
            runCatching {
                val people = faceStore.loadVisiblePeopleCached(BuffaloLFaceEngine.ENGINE_ID)
                val idx = faceStore.personMediaIndex(BuffaloLFaceEngine.ENGINE_ID, media.map { it.uri })
                people.associate { p -> p.displayName.lowercase(Locale.ROOT) to (idx[p.id]?.mediaUris ?: emptySet()) }
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        val matchedUris = HashSet<String>()
        var actionsApplied = 0

        for (rule in rules) {
            val tokens = rule.conditionValue
                .split(',', '|')
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }

            for (item in media) {
                val matched = when (rule.conditionType) {
                    RuleConditionType.IS_SCREENSHOT -> {
                        val hay = "${item.relativePath} ${item.name}".lowercase(Locale.ROOT)
                        hay.contains("screenshot") || hay.contains("screen_shot")
                    }
                    RuleConditionType.IS_VIDEO -> item.isVideo
                    RuleConditionType.FILENAME_OR_FOLDER -> {
                        val hay = "${item.relativePath}/${item.name}".lowercase(Locale.ROOT)
                        tokens.isNotEmpty() && tokens.any { hay.contains(it) }
                    }
                    RuleConditionType.OCR_CONTAINS -> {
                        if (tokens.isEmpty()) false else {
                            val txt = runCatching {
                                ocrStore.readForMedia(item.uri).joinToString(" ") { it.text }.lowercase(Locale.ROOT)
                            }.getOrDefault("")
                            txt.isNotEmpty() && tokens.any { txt.contains(it) }
                        }
                    }
                    RuleConditionType.TRANSCRIPT_CONTAINS -> {
                        if (tokens.isEmpty()) false else {
                            val txt = runCatching {
                                transcriptStore.getTranscript(item.uri)?.fullText?.lowercase(Locale.ROOT).orEmpty()
                            }.getOrDefault("")
                            txt.isNotEmpty() && tokens.any { txt.contains(it) }
                        }
                    }
                    RuleConditionType.PERSON_NAME -> {
                        tokens.any { t ->
                            peopleByName.entries.any { (name, uris) -> name.contains(t) && item.uri in uris }
                        }
                    }
                }

                if (matched) {
                    matchedUris.add(item.uri)
                    when (rule.actionType) {
                        RuleActionType.ADD_TAG -> {
                            val tag = rule.actionValue.trim()
                            if (tag.isNotEmpty()) {
                                onAddTag(item.uri, tag)
                                actionsApplied++
                            }
                        }
                        RuleActionType.ARCHIVE -> {
                            onArchive(item.uri)
                            actionsApplied++
                        }
                        RuleActionType.FAVOURITE -> {
                            onFavourite(item.uri)
                            actionsApplied++
                        }
                    }
                }
            }
        }
        AutomationRunSummary(
            rulesEvaluated = rules.size,
            itemsMatched = matchedUris.size,
            actionsApplied = actionsApplied
        )
    }
}
