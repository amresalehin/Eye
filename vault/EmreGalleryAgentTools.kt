package com.amresalehin.emregallery.pkm.vault

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import com.amresalehin.emregallery.core.preferences.EmreLimitsConfig
import com.amresalehin.emregallery.core.preferences.EmreLimitsStore
import com.amresalehin.emregallery.intelligence.ask.AiMetadataStore
import com.amresalehin.emregallery.intelligence.ask.EmreChatArtifact
import com.amresalehin.emregallery.people.data.FaceClusterStore
import com.amresalehin.emregallery.studio.imagetoolbox.develop.ColorSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.DevelopTreatment
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopEngine
import com.amresalehin.emregallery.studio.imagetoolbox.develop.EmreDevelopSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.LightSettings
import com.amresalehin.emregallery.studio.imagetoolbox.develop.WhiteBalancePreset
import com.amresalehin.emregallery.studio.imagetoolbox.develop.WhiteBalanceSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Session-scoped handle storing the most recent gallery search results so follow-up
 * `gallery_refine_search` calls preserve prior person/topic constraints (matching PoLang's
 * multi-turn narrowing semantics).
 */
data class EmreGallerySearchHandle(
    val mediaUris: List<String>,
    val query: String = "",
    val personName: String = "",
    val fromMs: Long? = null,
    val toMs: Long? = null,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

object EmreGallerySearchHandleStore {
    @Volatile
    var latest: EmreGallerySearchHandle? = null

    fun save(handle: EmreGallerySearchHandle) {
        latest = handle
    }

    fun get(): EmreGallerySearchHandle? = latest

    fun clear() {
        latest = null
    }
}

internal data class MediaRow(
    val uri: String,
    val displayName: String,
    val dateTakenMs: Long,
    val sizeBytes: Long
)

/**
 * Short-lived (30s TTL) in-memory cache for MediaStore row projections so parallel or
 * back-to-back gallery tool calls (search + refine + analytics + cleanup) avoid redundant
 * ContentResolver cursor scans.
 */
internal object EmreMediaIndexCache {
    private const val TTL_MS = 30_000L
    private const val MAX_ENTRIES = 4

    private data class Key(val fromMs: Long?, val toMs: Long?, val maxRows: Int)
    private data class Entry(val rows: List<MediaRow>, val cachedAtMs: Long)

    private val lock = Any()
    private val cache = LinkedHashMap<Key, Entry>(MAX_ENTRIES, 0.75f, true)

    fun getOrLoad(
        fromMs: Long?,
        toMs: Long?,
        maxRows: Int,
        nowMs: Long = System.currentTimeMillis(),
        loader: () -> List<MediaRow>
    ): List<MediaRow> {
        val key = Key(fromMs, toMs, maxRows)
        synchronized(lock) {
            val hit = cache[key]
            if (hit != null && (nowMs - hit.cachedAtMs) <= TTL_MS) {
                return hit.rows
            }
        }
        val loaded = loader()
        synchronized(lock) {
            cache[key] = Entry(loaded, nowMs)
            if (cache.size > MAX_ENTRIES) {
                val eldest = cache.entries.iterator().next().key
                cache.remove(eldest)
            }
        }
        return loaded
    }

    fun clear() {
        synchronized(lock) { cache.clear() }
    }
}

/**
 * Conversational Gallery, Analytics, Chart, Cleanup, and Emre Develop tools registered into
 * [VaultToolRegistry] to close all remaining capability gaps vs. PoLang's AI Chat.
 */
object EmreGalleryAgentTools {

    fun allTools(): List<VaultAgentTool> = listOf(
        GallerySearchTool,
        GalleryRefineSearchTool,
        GalleryListPeopleTool,
        GalleryAnalyticsTool,
        DrawChartTool,
        DevelopEditPhotoTool,
        GalleryCleanupPlanTool
    )

    private fun queryMediaRows(
        context: Context,
        fromMs: Long? = null,
        toMs: Long? = null,
        maxRows: Int = Int.MAX_VALUE
    ): List<MediaRow> {
        val effectiveMax = minOf(maxRows, EmreLimitsConfig.resolveLimit(EmreLimitsStore.load(context).galleryAgentMaxRows))
        return EmreMediaIndexCache.getOrLoad(fromMs, toMs, effectiveMax) {
        val out = ArrayList<MediaRow>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE
        )
        val clauses = ArrayList<String>()
        val args = ArrayList<String>()
        if (fromMs != null && fromMs > 0L) {
            clauses.add("${MediaStore.Images.Media.DATE_TAKEN} >= ?")
            args.add(fromMs.toString())
        }
        if (toMs != null && toMs > 0L) {
            clauses.add("${MediaStore.Images.Media.DATE_TAKEN} <= ?")
            args.add(toMs.toString())
        }
        val selection = clauses.takeIf { it.isNotEmpty() }?.joinToString(" AND ")
        val selectionArgs = args.takeIf { it.isNotEmpty() }?.toTypedArray()

        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Images.Media.DATE_TAKEN} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val takenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val addedCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                while (cursor.moveToNext() && out.size < effectiveMax) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id).toString()
                    val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                    val taken = if (takenCol >= 0) cursor.getLong(takenCol) else 0L
                    val addedSec = if (addedCol >= 0) cursor.getLong(addedCol) else 0L
                    val effectiveDate = if (taken > 0L) taken else addedSec * 1000L
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    out.add(MediaRow(uri, name, effectiveDate, size))
                }
            }
        }
        out
        }
    }

    private fun resolvePersonMediaUris(
        context: Context,
        personQuery: String,
        soloOnly: Boolean = false
    ): Pair<String, Set<String>>? {
        val needle = personQuery.trim()
        if (needle.isEmpty()) return null
        val store = FaceClusterStore.getInstance(context.applicationContext)
        val people = runCatching { store.loadAllPeopleCached() }.getOrDefault(emptyList())
        val matched = people.firstOrNull { it.displayName.equals(needle, ignoreCase = true) }
            ?: people.firstOrNull { it.displayName.contains(needle, ignoreCase = true) }
            ?: return null
        val uris = if (soloOnly) {
            runCatching { store.mediaUrisByFaceCount(matched.id, soloOnly = true) }.getOrDefault(emptySet())
        } else {
            runCatching { store.mediaUrisForPerson(matched.id) }.getOrDefault(emptySet())
        }
        return matched.displayName to uris
    }

    private object GallerySearchTool : VaultAgentTool {
        override val name = "gallery_search"
        override val description = "Search the user's on-device photo gallery by keyword/tag, person name, solo flag, and optional date range (fromMs/toMs). Renders an inline photo grid in chat."
        override val parametersSchema = JSONObject(
            """{"type":"object","properties":{"query":{"type":"string","description":"Scene, object, tag, or filename keyword"},"person":{"type":"string","description":"Optional named person in People clusters"},"solo_only":{"type":"boolean","description":"If true, return only solo photos of the person"},"fromMs":{"type":"number","description":"Optional inclusive start epoch milliseconds"},"toMs":{"type":"number","description":"Optional inclusive end epoch milliseconds"},"limit":{"type":"integer","description":"Max photos to return (default 24)"}}}"""
        )
        override val requiresUserConfirmation = false
        override val statusLabel = "Searching photo gallery…"

        override suspend fun execute(context: Context, args: JSONObject, scope: ToolExecutionScope): ToolExecutionResult {
            val query = args.optString("query", "").trim()
            val person = args.optString("person", "").trim()
            val soloOnly = args.optBoolean("solo_only", false)
            val fromMs = args.optLong("fromMs", 0L).takeIf { it > 0L }
            val toMs = args.optLong("toMs", 0L).takeIf { it > 0L }
            val limit = args.optInt("limit", 24).coerceIn(1, 100)

            var resolvedPersonName = ""
            val personSet: Set<String>? = if (person.isNotEmpty()) {
                val resolved = resolvePersonMediaUris(context, person, soloOnly)
                    ?: return ToolExecutionResult(
                        success = true,
                        content = "No named person matching '$person' was found in People. Use gallery_list_people to check available names."
                    )
                resolvedPersonName = resolved.first
                resolved.second
            } else {
                null
            }

            val aiMatches: Set<String>? = if (query.isNotEmpty()) {
                runCatching {
                    AiMetadataStore.getInstance(context.applicationContext)
                        .searchCompleted(query = query, limit = null)
                        .keys
                }.getOrDefault(emptySet())
            } else {
                null
            }

            // Fast path: when no date range is specified and indexed stores (FaceClusterStore / FTS5)
            // already narrowed the results, skip the MediaStore cursor scan entirely.
            var candidateUris: List<String> = if (fromMs == null && toMs == null && personSet != null && query.isEmpty()) {
                personSet.toList()
            } else if (fromMs == null && toMs == null && aiMatches != null && aiMatches.isNotEmpty()) {
                if (personSet != null) aiMatches.filter { it in personSet } else aiMatches.toList()
            } else {
                val allRows = queryMediaRows(context, fromMs = fromMs, toMs = toMs)
                var uris = allRows.map { it.uri }
                if (personSet != null) {
                    uris = uris.filter { it in personSet }
                }
                if (query.isNotEmpty()) {
                    val lowerQ = query.lowercase(Locale.US)
                    val nameMatches = allRows.filter { it.displayName.lowercase(Locale.US).contains(lowerQ) }
                        .mapTo(HashSet()) { it.uri }
                    val merged = (aiMatches ?: emptySet()) + nameMatches
                    uris = uris.filter { it in merged }
                }
                uris
            }

            EmreGallerySearchHandleStore.latest = EmreGallerySearchHandle(
                mediaUris = candidateUris,
                query = query,
                personName = resolvedPersonName,
                fromMs = fromMs,
                toMs = toMs
            )

            val limited = candidateUris.take(limit)
            val filterLabel = listOfNotNull(
                resolvedPersonName.takeIf { it.isNotEmpty() }?.let { if (soloOnly) "$it (solo)" else it },
                query.takeIf { it.isNotEmpty() },
                if (fromMs != null || toMs != null) "date-filtered" else null
            ).joinToString(" · ")

            val artifact = if (limited.isNotEmpty()) {
                EmreChatArtifact.PhotoGrid(
                    title = filterLabel.ifBlank { "Gallery Photos" },
                    totalCount = candidateUris.size,
                    mediaUris = limited,
                    filterSummary = filterLabel
                )
            } else null

            return ToolExecutionResult(
                success = true,
                content = buildString {
                    appendLine("Found ${candidateUris.size} matching photos (showing ${limited.size}).")
                    if (filterLabel.isNotBlank()) appendLine("Active filters: $filterLabel")
                    if (limited.isNotEmpty()) {
                        appendLine("Sample URIs: ${limited.take(6).joinToString(", ")}")
                    }
                }.trim(),
                artifacts = listOfNotNull(artifact)
            )
        }
    }

    private object GalleryRefineSearchTool : VaultAgentTool {
        override val name = "gallery_refine_search"
        override val description = "Narrow the previous gallery_search results by adding a date range, keyword, person, solo filter, or exclusion keyword while preserving prior constraints."
        override val parametersSchema = JSONObject(
            """{"type":"object","properties":{"constraint":{"type":"string","description":"Additional tag/scene/filename keyword"},"exclude_keyword":{"type":"string","description":"Exclude photos matching this filename/tag keyword (e.g. screenshot)"},"person":{"type":"string","description":"Optional additional person intersection"},"solo_only":{"type":"boolean"},"fromMs":{"type":"number"},"toMs":{"type":"number"},"limit":{"type":"integer"}}}"""
        )
        override val requiresUserConfirmation = false
        override val statusLabel = "Refining photo results…"

        override suspend fun execute(context: Context, args: JSONObject, scope: ToolExecutionScope): ToolExecutionResult {
            val prev = EmreGallerySearchHandleStore.latest
                ?: return ToolExecutionResult(
                    success = false,
                    content = "No active gallery search to refine. Call gallery_search first."
                )

            val constraint = args.optString("constraint", "").trim()
            val exclude = args.optString("exclude_keyword", "").trim().lowercase(Locale.US)
            val person = args.optString("person", "").trim()
            val soloOnly = args.optBoolean("solo_only", false)
            val fromMs = args.optLong("fromMs", 0L).takeIf { it > 0L } ?: prev.fromMs
            val toMs = args.optLong("toMs", 0L).takeIf { it > 0L } ?: prev.toMs
            val limit = args.optInt("limit", 24).coerceIn(1, 100)

            var refined = prev.mediaUris
            if (fromMs != null || toMs != null) {
                val dateValid = queryMediaRows(context, fromMs = fromMs, toMs = toMs).mapTo(HashSet()) { it.uri }
                refined = refined.filter { it in dateValid }
            }
            if (person.isNotEmpty()) {
                val resolved = resolvePersonMediaUris(context, person, soloOnly)
                    ?: return ToolExecutionResult(true, "No named person matching '$person' found.")
                refined = refined.filter { it in resolved.second }
            }
            if (constraint.isNotEmpty()) {
                val aiMatches = runCatching {
                    AiMetadataStore.getInstance(context.applicationContext)
                        .searchCompleted(query = constraint, limit = null)
                        .keys
                }.getOrDefault(emptySet())
                refined = refined.filter { it in aiMatches }
            }
            if (exclude.isNotEmpty()) {
                val excludedUris = queryMediaRows(context)
                    .filter { it.displayName.lowercase(Locale.US).contains(exclude) }
                    .mapTo(HashSet()) { it.uri }
                refined = refined.filterNot { it in excludedUris }
            }

            EmreGallerySearchHandleStore.latest = prev.copy(
                mediaUris = refined,
                fromMs = fromMs,
                toMs = toMs,
                updatedAtMillis = System.currentTimeMillis()
            )
            val limited = refined.take(limit)
            val label = listOfNotNull(
                prev.personName.takeIf { it.isNotEmpty() },
                constraint.takeIf { it.isNotEmpty() },
                exclude.takeIf { it.isNotEmpty() }?.let { "no $it" }
            ).joinToString(" · ").ifBlank { "Refined Photos" }

            val artifact = if (limited.isNotEmpty()) {
                EmreChatArtifact.PhotoGrid(
                    title = label,
                    totalCount = refined.size,
                    mediaUris = limited,
                    filterSummary = "Refined from ${prev.mediaUris.size} → ${refined.size}"
                )
            } else null

            return ToolExecutionResult(
                success = true,
                content = "Refined previous ${prev.mediaUris.size} photos down to ${refined.size} matches.",
                artifacts = listOfNotNull(artifact)
            )
        }
    }

    private object GalleryListPeopleTool : VaultAgentTool {
        override val name = "gallery_list_people"
        override val description = "List named people in the on-device People face clusters with their photo counts."
        override val parametersSchema = JSONObject(
            """{"type":"object","properties":{"limit":{"type":"integer","description":"Max people to list (default 25)"}}}"""
        )
        override val requiresUserConfirmation = false
        override val statusLabel = "Checking People clusters…"

        override suspend fun execute(context: Context, args: JSONObject, scope: ToolExecutionScope): ToolExecutionResult {
            val limit = args.optInt("limit", 25).coerceIn(1, 100)
            val people = runCatching {
                FaceClusterStore.getInstance(context.applicationContext).loadAllPeopleCached()
            }.getOrDefault(emptyList())
                .filter { !it.isHidden && it.displayName.isNotBlank() }
                .sortedByDescending { it.faceCount }
                .take(limit)

            if (people.isEmpty()) {
                return ToolExecutionResult(true, "No named people clusters found yet.")
            }
            val lines = people.joinToString("\n") { p -> "- ${p.displayName}: ${p.faceCount} faces" }
            return ToolExecutionResult(true, "Named people (${people.size}):\n$lines")
        }
    }

    private object GalleryAnalyticsTool : VaultAgentTool {
        override val name = "gallery_analytics"
        override val description = "Exact on-device gallery analytics without math errors. Supports operation: 'summary', 'monthly_timeline', 'top_tags', or 'person_stats'."
        override val parametersSchema = JSONObject(
            """{"type":"object","properties":{"operation":{"type":"string","enum":["summary","monthly_timeline","top_tags","person_stats"],"description":"Analytics query type"},"top_n":{"type":"integer","description":"Top items for tags/timeline/people (default 12)"}}}"""
        )
        override val requiresUserConfirmation = false
        override val statusLabel = "Analyzing gallery statistics…"

        override suspend fun execute(context: Context, args: JSONObject, scope: ToolExecutionScope): ToolExecutionResult {
            val op = args.optString("operation", "summary").trim().lowercase(Locale.US)
            val topN = args.optInt("top_n", 12).coerceIn(1, 36)
            val rows = queryMediaRows(context, maxRows = Int.MAX_VALUE)

            return when (op) {
                "monthly_timeline" -> {
                    val fmt = SimpleDateFormat("yyyy-MM", Locale.US)
                    val counts = sortedMapOf<String, Int>()
                    rows.forEach { r ->
                        if (r.dateTakenMs > 0L) {
                            val key = fmt.format(Date(r.dateTakenMs))
                            counts[key] = (counts[key] ?: 0) + 1
                        }
                    }
                    val recent = counts.entries.toList().takeLast(topN)
                    val labels = recent.joinToString(",") { it.key }
                    val values = recent.joinToString(",") { it.value.toString() }
                    ToolExecutionResult(
                        success = true,
                        content = "Monthly photo counts (${recent.size} months):\nlabels=$labels\nvalues=$values"
                    )
                }

                "top_tags" -> {
                    val completed = runCatching {
                        AiMetadataStore.getInstance(context.applicationContext).getAllCompleted()
                    }.getOrDefault(emptyMap())
                    val freq = HashMap<String, Int>()
                    completed.values.forEach { analysis ->
                        analysis.tags.forEach { tag ->
                            val clean = tag.trim().lowercase(Locale.US)
                            if (clean.isNotEmpty()) freq[clean] = (freq[clean] ?: 0) + 1
                        }
                    }
                    val top = freq.entries.sortedByDescending { it.value }.take(topN)
                    if (top.isEmpty()) {
                        ToolExecutionResult(true, "No AI tags indexed yet.")
                    } else {
                        val labels = top.joinToString(",") { it.key }
                        val values = top.joinToString(",") { it.value.toString() }
                        ToolExecutionResult(
                            true,
                            "Top tags (${top.size}):\nlabels=$labels\nvalues=$values"
                        )
                    }
                }

                "person_stats" -> {
                    val people = runCatching {
                        FaceClusterStore.getInstance(context.applicationContext).loadAllPeopleCached()
                    }.getOrDefault(emptyList())
                        .filter { !it.isHidden && it.displayName.isNotBlank() }
                        .sortedByDescending { it.faceCount }
                        .take(topN)
                    val labels = people.joinToString(",") { it.displayName }
                    val values = people.joinToString(",") { it.faceCount.toString() }
                    ToolExecutionResult(
                        true,
                        "Named people (${people.size}):\nlabels=$labels\nvalues=$values"
                    )
                }

                else -> {
                    val totalBytes = rows.sumOf { it.sizeBytes }
                    val aiTagged = runCatching {
                        AiMetadataStore.getInstance(context.applicationContext).getTotalCompletedCount()
                    }.getOrDefault(0)
                    val namedPeople = runCatching {
                        FaceClusterStore.getInstance(context.applicationContext)
                            .loadAllPeopleCached()
                            .count { !it.isHidden && it.displayName.isNotBlank() }
                    }.getOrDefault(0)
                    val totalGb = totalBytes / (1024.0 * 1024.0 * 1024.0)
                    ToolExecutionResult(
                        true,
                        String.format(
                            Locale.US,
                            "Gallery summary: %d photos (%.2f GB), %d AI-tagged, %d named people.",
                            rows.size,
                            totalGb,
                            aiTagged,
                            namedPeople
                        )
                    )
                }
            }
        }
    }

    internal object DrawChartTool : VaultAgentTool {
        override val name = "draw_chart"
        override val description = "Render a native bar, line, or pie chart directly inside the chat bubble. Use only when the user asks for a chart or visual plot."
        override val parametersSchema = JSONObject(
            """{"type":"object","required":["type","title","labels","values"],"properties":{"type":{"type":"string","enum":["bar","line","pie"]},"title":{"type":"string"},"labels":{"type":"string","description":"Comma-separated category/x-axis labels"},"values":{"type":"string","description":"Comma-separated numeric values matching labels"},"unit":{"type":"string","description":"Optional unit label (e.g. photos, MB)"}}}"""
        )
        override val requiresUserConfirmation = false
        override val statusLabel = "Rendering chart…"

        override suspend fun execute(context: Context, args: JSONObject, scope: ToolExecutionScope): ToolExecutionResult {
            val type = args.optString("type")
                .takeIf { it.isNotBlank() }
                ?.trim()
                ?.lowercase(Locale.US)
                ?: args.optString("chart_type", "bar").trim().lowercase(Locale.US)
            val title = args.optString("title", "Chart").trim()
            val labelArray = args.optJSONArray("labels")
            val labels = if (labelArray != null) {
                buildList {
                    for (index in 0 until labelArray.length()) {
                        if (!labelArray.isNull(index)) {
                            labelArray.optString(index).trim().takeIf { it.isNotEmpty() }?.let(::add)
                        }
                    }
                }
            } else {
                args.optString("labels", "")
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            }
            val valueArray = args.optJSONArray("values")
            val values = if (valueArray != null) {
                buildList {
                    for (index in 0 until valueArray.length()) {
                        val value = valueArray.optDouble(index, Double.NaN)
                        if (value.isFinite()) add(value.toFloat())
                    }
                }
            } else {
                args.optString("values", "")
                    .split(',')
                    .mapNotNull { it.trim().toFloatOrNull() }
            }
            val unit = args.optString("unit", "").trim()

            if (labels.isEmpty() || values.isEmpty()) {
                return ToolExecutionResult(false, "draw_chart requires non-empty comma-separated labels and numeric values.")
            }

            val artifact = EmreChatArtifact.ChartCard(
                chartType = type,
                title = title,
                labels = labels,
                values = values,
                unit = unit
            )
            return ToolExecutionResult(
                success = true,
                content = "Rendered $type chart '$title' with ${minOf(labels.size, values.size)} points.",
                artifacts = listOf(artifact)
            )
        }
    }

    private object DevelopEditPhotoTool : VaultAgentTool {
        override val name = "develop_edit_photo"
        override val description = "Edit a photo in-place using Emre Develop (exposure, contrast, highlights, shadows, saturation, vibrance, warmth temp_k, black_and_white, or auto_enhance) and render a preview directly in chat."
        override val parametersSchema = JSONObject(
            """{"type":"object","properties":{"media_uri":{"type":"string","description":"content:// or file:// URI (defaults to latest found photo)"},"auto_enhance":{"type":"boolean"},"exposure":{"type":"number","description":"-3.0 to +3.0 EV"},"contrast":{"type":"number","description":"-100 to +100"},"highlights":{"type":"number","description":"-100 to +100"},"shadows":{"type":"number","description":"-100 to +100"},"saturation":{"type":"number","description":"-100 to +100"},"vibrance":{"type":"number","description":"-100 to +100"},"temp_k":{"type":"number","description":"2500 (cool) to 10000 (warm), neutral 6500"},"black_and_white":{"type":"boolean"}}}"""
        )
        override val requiresUserConfirmation = false
        override val statusLabel = "Editing photo with Emre Develop…"

        override suspend fun execute(context: Context, args: JSONObject, scope: ToolExecutionScope): ToolExecutionResult {
            val rawUri = args.optString("media_uri", "").trim()
                .ifBlank { EmreGallerySearchHandleStore.latest?.mediaUris?.firstOrNull().orEmpty() }
            if (rawUri.isEmpty()) {
                return ToolExecutionResult(false, "No photo URI provided and no recent gallery search photo is available.")
            }

            val highQuality = args.optBoolean("high_quality", false)
            val sourceBmp = decodeScaledBitmap(context, rawUri, maxDim = if (highQuality) 1600 else 1280)
                ?: return ToolExecutionResult(false, "Unable to open photo at $rawUri.")

            var settings = EmreDevelopSettings(
                treatment = if (args.optBoolean("black_and_white", false)) DevelopTreatment.BLACK_AND_WHITE else DevelopTreatment.COLOR,
                wb = WhiteBalanceSettings(
                    preset = if (args.has("temp_k")) WhiteBalancePreset.CUSTOM else WhiteBalancePreset.AS_SHOT,
                    tempK = args.optDouble("temp_k", 6500.0).toFloat().coerceIn(2500f, 10000f)
                ),
                light = LightSettings(
                    exposure = args.optDouble("exposure", 0.0).toFloat().coerceIn(-3f, 3f),
                    contrast = args.optDouble("contrast", 0.0).toFloat().coerceIn(-100f, 100f),
                    highlights = args.optDouble("highlights", 0.0).toFloat().coerceIn(-100f, 100f),
                    shadows = args.optDouble("shadows", 0.0).toFloat().coerceIn(-100f, 100f)
                ),
                color = ColorSettings(
                    vibrance = args.optDouble("vibrance", 0.0).toFloat().coerceIn(-100f, 100f),
                    saturation = args.optDouble("saturation", 0.0).toFloat().coerceIn(-100f, 100f)
                )
            )
            if (args.optBoolean("auto_enhance", false)) {
                settings = EmreDevelopEngine.computeAutoDevelop(sourceBmp, settings)
            }

            val rendered = EmreDevelopEngine.render(sourceBmp, settings, draft = !highQuality)
            val outDir = File(context.cacheDir, "emre_chat_edits").apply { mkdirs() }
            val outFile = File(outDir, "edit_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { fos ->
                rendered.compress(Bitmap.CompressFormat.JPEG, if (highQuality) 92 else 88, fos)
            }
            if (rendered !== sourceBmp) rendered.recycle()
            sourceBmp.recycle()

            val summaryParts = buildList {
                if (args.optBoolean("auto_enhance", false)) add("Auto Enhance")
                if (args.optBoolean("black_and_white", false)) add("B&W")
                if (args.has("exposure")) add("Exposure ${args.optDouble("exposure")}")
                if (args.has("contrast")) add("Contrast ${args.optDouble("contrast").toInt()}")
                if (args.has("temp_k")) add("Temp ${args.optDouble("temp_k").toInt()}K")
                if (args.has("saturation")) add("Saturation ${args.optDouble("saturation").toInt()}")
            }.joinToString(" · ").ifBlank { "Custom Emre Develop recipe" }

            return ToolExecutionResult(
                success = true,
                content = "Edited photo saved to ${outFile.absolutePath} ($summaryParts).",
                artifacts = listOf(
                    EmreChatArtifact.EditedPhoto(
                        sourceUri = rawUri,
                        editedFilePath = outFile.absolutePath,
                        adjustmentsSummary = summaryParts
                    )
                )
            )
        }

        private fun decodeScaledBitmap(context: Context, uriStr: String, maxDim: Int): Bitmap? {
            return runCatching {
                val uri = Uri.parse(uriStr)
                val open = {
                    if (uri.scheme == "file" || uriStr.startsWith("/")) {
                        File(uri.path ?: uriStr).inputStream()
                    } else {
                        context.contentResolver.openInputStream(uri)
                    }
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val w = bounds.outWidth
                val h = bounds.outHeight
                if (w <= 0 || h <= 0) return@runCatching null
                var sample = 1
                while (maxOf(w, h) / sample > maxDim) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                open()?.use { BitmapFactory.decodeStream(it, null, opts) }
            }.getOrNull()
        }
    }

    private object GalleryCleanupPlanTool : VaultAgentTool {
        override val name = "gallery_cleanup_plan"
        override val description = "Generate an on-device storage cleanup plan identifying screenshots and oversized clutter while protecting face-tagged photos."
        override val parametersSchema = JSONObject(
            """{"type":"object","properties":{"category":{"type":"string","enum":["screenshots","large_files","all"],"description":"Cleanup target category"}}}"""
        )
        override val requiresUserConfirmation = false
        override val statusLabel = "Building cleanup plan…"

        override suspend fun execute(context: Context, args: JSONObject, scope: ToolExecutionScope): ToolExecutionResult {
            val category = args.optString("category", "all").trim().lowercase(Locale.US)
            val rows = queryMediaRows(context, maxRows = Int.MAX_VALUE)
            val faceProtected = runCatching {
                FaceClusterStore.getInstance(context.applicationContext).getMediaUrisWithFaces()
            }.getOrDefault(emptySet())

            val candidates = rows.filter { row ->
                if (row.uri in faceProtected) return@filter false
                val lower = row.displayName.lowercase(Locale.US)
                val isScreenshot = lower.contains("screenshot") || lower.startsWith("screen_")
                val isLarge = row.sizeBytes >= 8L * 1024L * 1024L
                when (category) {
                    "screenshots" -> isScreenshot
                    "large_files" -> isLarge
                    else -> isScreenshot || isLarge
                }
            }
            val totalBytes = candidates.sumOf { it.sizeBytes }
            val artifact = EmreChatArtifact.CleanupPlan(
                title = "Storage Cleanup Plan",
                candidateCount = candidates.size,
                reclaimableBytes = totalBytes,
                protectedCount = faceProtected.size,
                sampleUris = candidates.take(4).map { it.uri }
            )
            return ToolExecutionResult(
                success = true,
                content = String.format(
                    Locale.US,
                    "Cleanup plan ready: %d candidates (%.1f MB reclaimable), %d face-tagged photos protected.",
                    candidates.size,
                    totalBytes / (1024.0 * 1024.0),
                    faceProtected.size
                ),
                artifacts = listOf(artifact)
            )
        }
    }
}
