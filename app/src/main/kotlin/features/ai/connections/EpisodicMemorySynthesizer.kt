package com.amresalehin.emre.ai.connections

import android.content.Context
import com.amresalehin.emre.ai.embeddings.MediaKnowledgeStore
import com.amresalehin.emre.ai.embeddings.SemanticIndexingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.coroutines.coroutineContext

internal object EpisodicMemorySynthesizer {

    private val DAY_KEY_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)
    private val DAY_LABEL_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

    private val WORD_SPLIT_REGEX = Regex("[^a-z0-9]+")
    private val EVIDENCE_STOPWORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "your", "about",
        "into", "over", "after", "before", "under", "between", "through", "during",
        "photo", "image", "note", "file", "document", "page", "section", "http", "https",
        "www", "com", "jpg", "jpeg", "png", "pdf", "img", "dsc", "pxl", "vid", "mp4",
        "what", "when", "where", "which", "while", "there", "their", "these", "those",
        "would", "could", "should", "being", "been", "were", "also", "more", "most",
        "some", "such", "than", "then", "them", "they", "only", "very", "just", "like"
    )

    /**
     * Synthesizes episodic `EVENT` nodes by grouping photos, notes, files, and web clips
     * captured on the same day + location/person (or multi-modal same-day episodes),
     * hydrating member text/OCR excerpts, and generating AI-authored titles & narrative
     * summaries via Cloud LLM or On-Device GGUF (with topic-anchored offline fallback).
     */
    suspend fun synthesizeEpisodicEvents(context: Context): Int = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        if (!ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)) return@withContext 0
        val store = KnowledgeGraphStore.getInstance(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val (entities, relations) = withContext(Dispatchers.IO) {
            store.getAllEntities(limit = 0) to store.getAllRelations(limit = 0)
        }
        coroutineContext.ensureActive()
        if (entities.size < 2) return@withContext 0

        val entityById = HashMap<String, GraphEntity>(entities.size * 2)
        for (e in entities) entityById[e.id] = e

        val locationByItem = HashMap<String, GraphEntity>()
        val peopleByItem = HashMap<String, MutableList<GraphEntity>>()
        for (rel in relations) {
            when (rel.relationType) {
                GraphRelationType.TAKEN_AT -> {
                    val loc = entityById[rel.targetId]
                    if (loc != null && loc.kind == GraphNodeKind.LOCATION) {
                        locationByItem[rel.sourceId] = loc
                    }
                }
                GraphRelationType.FEATURES_PERSON -> {
                    val person = entityById[rel.targetId]
                    if (person != null && person.kind == GraphNodeKind.PERSON) {
                        peopleByItem.getOrPut(rel.sourceId) { ArrayList(2) }.add(person)
                    }
                }
                else -> Unit
            }
        }

        val zone = ZoneId.systemDefault()
        val episodicKinds = setOf(
            GraphNodeKind.PHOTO,
            GraphNodeKind.NOTE,
            GraphNodeKind.FILE,
            GraphNodeKind.WEB_CLIP
        )

        data class EpisodeKey(val dayKey: String, val anchorId: String?, val anchorLabel: String?)
        val buckets = LinkedHashMap<EpisodeKey, ArrayList<GraphEntity>>()

        for (e in entities) {
            if (e.kind !in episodicKinds || e.timestampMillis <= 0L) continue
            val localDate = runCatching {
                Instant.ofEpochMilli(e.timestampMillis).atZone(zone).toLocalDate()
            }.getOrNull() ?: continue
            val dayKey = localDate.format(DAY_KEY_FORMATTER)
            val loc = locationByItem[e.id]
            val key = EpisodeKey(dayKey = dayKey, anchorId = loc?.id, anchorLabel = loc?.label)
            buckets.getOrPut(key) { ArrayList() }.add(e)
        }

        val drafts = ArrayList<EpisodeDraft>()
        for ((key, members) in buckets) {
            coroutineContext.ensureActive()
            val distinctKinds = members.map { it.kind }.toSet()
            val qualifies = distinctKinds.size >= 2 ||
                (key.anchorLabel != null && members.size >= 3) ||
                members.size >= 5
            if (!qualifies) continue

            val firstTs = members.minOf { it.timestampMillis }
            val dayPretty = runCatching {
                Instant.ofEpochMilli(firstTs).atZone(zone).toLocalDate().format(DAY_LABEL_FORMATTER)
            }.getOrDefault(key.dayKey)

            val uniquePeople = members
                .flatMap { peopleByItem[it.id].orEmpty() }
                .distinctBy { it.id }
                .take(6)

            // Prioritize textual modalities first so AI has rich grounding context
            val prioritizedMembers = members.sortedBy { m ->
                when (m.kind) {
                    GraphNodeKind.NOTE -> 0
                    GraphNodeKind.WEB_CLIP -> 1
                    GraphNodeKind.FILE -> 2
                    else -> 3
                }
            }.take(6)

            val excerpts = withContext(Dispatchers.IO) {
                prioritizedMembers.mapNotNull { m ->
                    val raw = runCatching {
                        knowledgeStore.getDocumentFullText(m.sourceUri.ifBlank { m.id })
                    }.getOrNull().orEmpty().ifBlank { m.description }
                    val clean = raw.replace(Regex("\\s+"), " ").trim().take(180)
                    if (clean.isNotBlank()) "${m.kind.wire}:${m.label} — $clean"
                    else if (m.label.isNotBlank()) "${m.kind.wire}:${m.label}"
                    else null
                }
            }

            val topPerson = uniquePeople.firstOrNull()
            val fallback = buildSmartFallbackEpisode(
                dayPretty = dayPretty,
                anchorLabel = key.anchorLabel,
                topPersonLabel = topPerson?.label,
                members = members,
                excerpts = excerpts
            )

            val slug = (key.anchorLabel ?: topPerson?.label ?: "day")
                .lowercase(Locale.ROOT)
                .replace(WORD_SPLIT_REGEX, "_")
                .trim('_')
                .take(24)
            val eventId = "event:${key.dayKey}:$slug"

            drafts.add(
                EpisodeDraft(
                    eventId = eventId,
                    dayKey = key.dayKey,
                    dayPretty = dayPretty,
                    firstTs = firstTs,
                    anchorId = key.anchorId,
                    anchorLabel = key.anchorLabel,
                    members = members,
                    people = uniquePeople,
                    excerpts = excerpts,
                    fallback = fallback
                )
            )
        }

        if (drafts.isEmpty()) return@withContext 0

        // Batch AI narrative synthesis for the 12 newest/richest episodes
        val newestDrafts = drafts.sortedByDescending { it.firstTs }.take(12)
        val aiNarrativesByIndex = synthesizeEpisodeNarrativesWithAi(appCtx, newestDrafts)
        val aiByEventId = HashMap<String, SynthesizedEpisodeNarrative>(aiNarrativesByIndex.size * 2)
        aiNarrativesByIndex.forEach { (idx, narrative) ->
            newestDrafts.getOrNull(idx)?.let { aiByEventId[it.eventId] = narrative }
        }

        var synthesized = 0
        for (draft in drafts) {
            coroutineContext.ensureActive()
            val narrative = aiByEventId[draft.eventId] ?: continue
            val taggedDescription = if (narrative.aiGenerated && !narrative.summary.startsWith("AI · ")) {
                "AI · ${narrative.summary}"
            } else {
                narrative.summary
            }
            val ok = withContext(Dispatchers.IO) {
                store.upsertEventEntityWithMembers(
                    eventId = draft.eventId,
                    label = narrative.title,
                    description = taggedDescription,
                    timestampMillis = draft.firstTs,
                    memberIds = draft.members.map { it.id },
                    locationId = draft.anchorId,
                    personIds = draft.people.map { it.id }
                )
            }
            if (ok) synthesized++
        }
        synthesized
    }

    /**
     * Re-synthesizes a single episodic `EVENT` node with the active Cloud or On-Device AI model,
     * refreshing its human-readable title and narrative summary in [KnowledgeGraphStore].
     */
    suspend fun reSynthesizeSingleEpisode(context: Context, eventId: String): Boolean = withContext(Dispatchers.Default) {
        val appCtx = context.applicationContext
        val store = KnowledgeGraphStore.getInstance(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val (entities, relations) = withContext(Dispatchers.IO) {
            store.getAllEntities(limit = 0) to store.getAllRelations(limit = 0)
        }
        val entityById = entities.associateBy { it.id }
        val eventEntity = entityById[eventId] ?: return@withContext false

        val memberIds = relations
            .filter { it.targetId == eventId || it.sourceId == eventId }
            .map { if (it.sourceId == eventId) it.targetId else it.sourceId }
            .distinct()
        val connected = memberIds.mapNotNull { entityById[it] }
        val members = connected.filter {
            it.kind in setOf(GraphNodeKind.PHOTO, GraphNodeKind.NOTE, GraphNodeKind.FILE, GraphNodeKind.WEB_CLIP)
        }
        val location = connected.firstOrNull { it.kind == GraphNodeKind.LOCATION }
        val people = connected.filter { it.kind == GraphNodeKind.PERSON }.take(6)

        val dayPretty = if (eventEntity.timestampMillis > 0L) {
            runCatching {
                Instant.ofEpochMilli(eventEntity.timestampMillis)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate()
                    .format(DAY_LABEL_FORMATTER)
            }.getOrDefault("")
        } else ""

        val excerpts = withContext(Dispatchers.IO) {
            members.take(8).mapNotNull { m ->
                val raw = runCatching {
                    knowledgeStore.getDocumentFullText(m.sourceUri.ifBlank { m.id })
                }.getOrNull().orEmpty().ifBlank { m.description }
                val clean = raw.replace(Regex("\\s+"), " ").trim().take(200)
                if (clean.isNotBlank()) "${m.kind.wire}:${m.label} — $clean"
                else if (m.label.isNotBlank()) "${m.kind.wire}:${m.label}"
                else null
            }
        }

        val draft = EpisodeDraft(
            eventId = eventId,
            dayKey = "",
            dayPretty = dayPretty,
            firstTs = eventEntity.timestampMillis,
            anchorId = location?.id,
            anchorLabel = location?.label,
            members = members,
            people = people,
            excerpts = excerpts,
            fallback = buildSmartFallbackEpisode(
                dayPretty = dayPretty.ifBlank { eventEntity.label },
                anchorLabel = location?.label,
                topPersonLabel = people.firstOrNull()?.label,
                members = members,
                excerpts = excerpts
            )
        )

        if (!ConnectionGraphAiEngine.isAnyAiAvailable(appCtx)) return@withContext false
        val aiMap = synthesizeEpisodeNarrativesWithAi(appCtx, listOf(draft))
        val narrative = aiMap[0] ?: return@withContext false
        val taggedDesc = if (narrative.aiGenerated && !narrative.summary.startsWith("AI · ")) {
            "AI · ${narrative.summary}"
        } else {
            narrative.summary
        }

        withContext(Dispatchers.IO) {
            store.upsertEventEntityWithMembers(
                eventId = eventId,
                label = narrative.title,
                description = taggedDesc,
                timestampMillis = eventEntity.timestampMillis,
                memberIds = members.map { it.id },
                locationId = location?.id,
                personIds = people.map { it.id }
            )
        }
    }

    private suspend fun synthesizeEpisodeNarrativesWithAi(
        context: Context,
        drafts: List<EpisodeDraft>
    ): Map<Int, SynthesizedEpisodeNarrative> {
        if (drafts.isEmpty()) return emptyMap()
        val systemPrompt = GraphPromptSettings.getSystemPrompt(context, GraphPromptSlot.EPISODIC_SYNTHESIS)
        val headerInstr = GraphPromptSettings.getUserInstructions(context, GraphPromptSlot.EPISODIC_SYNTHESIS)

        val userPrompt = buildString {
            appendLine(headerInstr.trim())
            drafts.forEachIndexed { idx, d ->
                appendLine("[$idx] Date: ${d.dayPretty}")
                if (!d.anchorLabel.isNullOrBlank()) appendLine("  Location: ${d.anchorLabel}")
                if (d.people.isNotEmpty()) appendLine("  People: ${d.people.joinToString(", ") { it.label }}")
                appendLine("  Items: ${d.members.size} (${d.members.groupingBy { it.kind.wire }.eachCount().entries.joinToString(", ") { "${it.value} ${it.key}" }})")
                d.excerpts.take(5).forEach { ex ->
                    appendLine("  - $ex")
                }
            }
        }

        val completion = IntelligentLinkEngine.completeWithConfiguredAi(
            context = context,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxTokens = 1100
        ) ?: return emptyMap()

        return parseEpisodeSynthesisJson(completion.first, drafts.size)
    }

    internal fun parseEpisodeSynthesisJson(
        raw: String,
        maxCount: Int
    ): Map<Int, SynthesizedEpisodeNarrative> {
        val start = raw.indexOf('[')
        val end = raw.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyMap()
        val arr = runCatching { JSONArray(raw.substring(start, end + 1)) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<Int, SynthesizedEpisodeNarrative>()
        for (k in 0 until arr.length()) {
            val obj = arr.optJSONObject(k) ?: continue
            val idx = obj.optInt("i", -1)
            if (idx !in 0 until maxCount) continue
            val title = obj.optString("title").trim().take(64)
            val summary = obj.optString("summary").trim().take(240)
            if (title.isNotBlank() && summary.isNotBlank()) {
                out[idx] = SynthesizedEpisodeNarrative(
                    title = title,
                    summary = summary,
                    aiGenerated = true
                )
            }
        }
        return out
    }

    internal fun extractEpisodeTopics(excerpts: List<String>, maxTopics: Int = 3): List<String> {
        if (excerpts.isEmpty()) return emptyList()
        val counts = LinkedHashMap<String, Int>()
        for (text in excerpts) {
            val seenInExcerpt = HashSet<String>()
            for (tok in WORD_SPLIT_REGEX.split(text.lowercase(Locale.ROOT))) {
                if (tok.length < 4 || tok in EVIDENCE_STOPWORDS || tok.all(Char::isDigit)) continue
                if (seenInExcerpt.add(tok)) {
                    counts[tok] = (counts[tok] ?: 0) + 1
                }
            }
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key.length })
            .take(maxTopics)
            .map { it.key.replaceFirstChar { ch -> ch.titlecase(Locale.getDefault()) } }
    }

    internal fun buildSmartFallbackEpisode(
        dayPretty: String,
        anchorLabel: String?,
        topPersonLabel: String?,
        members: List<GraphEntity>,
        excerpts: List<String>
    ): SynthesizedEpisodeNarrative {
        val topics = extractEpisodeTopics(excerpts, maxTopics = 3)
        val photoCnt = members.count { it.kind == GraphNodeKind.PHOTO }
        val noteCnt = members.count { it.kind == GraphNodeKind.NOTE }
        val fileCnt = members.count { it.kind == GraphNodeKind.FILE }
        val webCnt = members.count { it.kind == GraphNodeKind.WEB_CLIP }

        val modalityParts = buildList {
            if (photoCnt > 0) add("$photoCnt ${if (photoCnt == 1) "photo" else "photos"}")
            if (noteCnt > 0) add("$noteCnt ${if (noteCnt == 1) "note" else "notes"}")
            if (fileCnt > 0) add("$fileCnt ${if (fileCnt == 1) "file" else "files"}")
            if (webCnt > 0) add("$webCnt ${if (webCnt == 1) "web clip" else "web clips"}")
        }

        val title = when {
            topics.isNotEmpty() && !anchorLabel.isNullOrBlank() ->
                "${topics.take(2).joinToString(" & ")} · ${anchorLabel.take(24)}"
            topics.isNotEmpty() && !topPersonLabel.isNullOrBlank() ->
                "${topics.first()} with ${topPersonLabel.take(20)}"
            topics.isNotEmpty() ->
                "$dayPretty · ${topics.take(2).joinToString(" & ")}"
            !anchorLabel.isNullOrBlank() ->
                "$dayPretty · ${anchorLabel.take(28)}"
            !topPersonLabel.isNullOrBlank() ->
                "$dayPretty · ${topPersonLabel.take(24)}"
            else ->
                "$dayPretty · ${modalityParts.take(2).joinToString(" & ").ifBlank { "Episode" }}"
        }

        val summary = buildString {
            if (topics.isNotEmpty()) {
                append("Themes: ")
                append(topics.joinToString(", "))
                append(" · ")
            }
            append(modalityParts.joinToString(" · "))
            if (!anchorLabel.isNullOrBlank()) {
                append(" · ")
                append(anchorLabel)
            }
        }

        return SynthesizedEpisodeNarrative(
            title = title,
            summary = summary,
            aiGenerated = false
        )
    }

}
