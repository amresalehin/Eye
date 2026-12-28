package com.amresalehin.emregallery.studio.batchorganizer

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON serialization and deserialization for [BatchWorkflow], [FolderAutomationRule],
 * [BatchUndoBatch], and [BatchRunLogEntry].
 */
internal object BatchAutomationSerializer {

    internal fun serializeWorkflows(items: List<BatchWorkflow>): JSONArray = JSONArray().apply {
        items.forEach { w ->
            put(JSONObject().apply {
                put("id", w.id)
                put("name", w.name)
                put("presetIds", JSONArray(w.presetIds))
                put("enabled", w.enabled)
                w.lastRunMillis?.let { put("lastRunMillis", it) }
                put("createdAtMillis", w.createdAtMillis)
                put("schedule", JSONObject().apply {
                    put("mode", w.schedule.mode.name)
                    put("intervalHours", w.schedule.intervalHours)
                    put("daysOfWeek", JSONArray(w.schedule.daysOfWeek.toList()))
                    put("hourOfDay", w.schedule.hourOfDay)
                    put("minute", w.schedule.minute)
                    put("requireWifi", w.schedule.requireWifi)
                    put("requireCharging", w.schedule.requireCharging)
                })
            })
        }
    }

    internal fun parseWorkflows(arr: JSONArray): List<BatchWorkflow> =
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val s = o.optJSONObject("schedule")
                val days = s?.optJSONArray("daysOfWeek")?.let { d ->
                    (0 until d.length()).map { d.getInt(it) }.toSet()
                } ?: setOf(1, 2, 3, 4, 5, 6, 7)
                BatchWorkflow(
                    id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    name = o.optString("name", "Workflow"),
                    presetIds = o.optJSONArray("presetIds").toStringList(),
                    schedule = WorkflowSchedule(
                        mode = enumOrDefault(s?.optString("mode") ?: "", WorkflowScheduleMode.MANUAL),
                        intervalHours = s?.optInt("intervalHours", 24) ?: 24,
                        daysOfWeek = days,
                        hourOfDay = s?.optInt("hourOfDay", 2) ?: 2,
                        minute = s?.optInt("minute", 0) ?: 0,
                        requireWifi = s?.optBoolean("requireWifi", false) ?: false,
                        requireCharging = s?.optBoolean("requireCharging", false) ?: false
                    ),
                    enabled = o.optBoolean("enabled", true),
                    lastRunMillis = if (o.has("lastRunMillis") && !o.isNull("lastRunMillis")) o.optLong("lastRunMillis") else null,
                    createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis())
                )
            }.getOrNull()
        }

    internal fun serializeWatchers(items: List<FolderAutomationRule>): JSONArray = JSONArray().apply {
        items.forEach { r ->
            put(JSONObject().apply {
                put("id", r.id)
                put("name", r.name)
                put("watchFolderPath", r.watchFolderPath)
                r.presetId?.let { put("presetId", it) }
                r.workflowId?.let { put("workflowId", it) }
                put("settleDelaySeconds", r.settleDelaySeconds)
                put("includeSubfolders", r.includeSubfolders)
                put("enabled", r.enabled)
                r.lastTriggeredMillis?.let { put("lastTriggeredMillis", it) }
                put("createdAtMillis", r.createdAtMillis)
            })
        }
    }

    internal fun parseWatchers(arr: JSONArray): List<FolderAutomationRule> =
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                FolderAutomationRule(
                    id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    name = o.optString("name", "Watcher"),
                    watchFolderPath = o.optString("watchFolderPath", ""),
                    presetId = o.optNullableString("presetId"),
                    workflowId = o.optNullableString("workflowId"),
                    settleDelaySeconds = o.optInt("settleDelaySeconds", 5),
                    includeSubfolders = o.optBoolean("includeSubfolders", false),
                    enabled = o.optBoolean("enabled", true),
                    lastTriggeredMillis = if (o.has("lastTriggeredMillis") && !o.isNull("lastTriggeredMillis")) o.optLong("lastTriggeredMillis") else null,
                    createdAtMillis = o.optLong("createdAtMillis", System.currentTimeMillis())
                )
            }.getOrNull()
        }

    internal fun serializeUndoBatches(items: List<BatchUndoBatch>): JSONArray = JSONArray().apply {
        items.forEach { b ->
            put(JSONObject().apply {
                put("id", b.id)
                put("label", b.label)
                put("timestampMillis", b.timestampMillis)
                put("operations", JSONArray().apply {
                    b.operations.forEach { op ->
                        put(JSONObject().apply {
                            put("fromPath", op.fromPath)
                            put("toPath", op.toPath)
                            put("wasCopy", op.wasCopy)
                        })
                    }
                })
            })
        }
    }

    internal fun parseUndoBatches(arr: JSONArray): List<BatchUndoBatch> =
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                val opsArr = o.optJSONArray("operations") ?: JSONArray()
                val ops = (0 until opsArr.length()).mapNotNull { j ->
                    val op = opsArr.optJSONObject(j) ?: return@mapNotNull null
                    BatchUndoOperation(
                        fromPath = op.optString("fromPath"),
                        toPath = op.optString("toPath"),
                        wasCopy = op.optBoolean("wasCopy", false)
                    )
                }
                BatchUndoBatch(
                    id = o.optString("id"),
                    label = o.optString("label"),
                    timestampMillis = o.optLong("timestampMillis"),
                    operations = ops
                )
            }.getOrNull()
        }

    internal fun serializeRunLogs(items: List<BatchRunLogEntry>): JSONArray = JSONArray().apply {
        items.forEach { e ->
            put(JSONObject().apply {
                put("id", e.id)
                put("timestampMillis", e.timestampMillis)
                put("trigger", e.trigger)
                put("title", e.title)
                put("processed", e.processed)
                put("skipped", e.skipped)
                put("failed", e.failed)
                put("bytesSaved", e.bytesSaved)
                put("summary", e.summary)
            })
        }
    }

    internal fun parseRunLogs(arr: JSONArray): List<BatchRunLogEntry> =
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                BatchRunLogEntry(
                    id = o.optString("id"),
                    timestampMillis = o.optLong("timestampMillis"),
                    trigger = o.optString("trigger", "Manual"),
                    title = o.optString("title", ""),
                    processed = o.optInt("processed", 0),
                    skipped = o.optInt("skipped", 0),
                    failed = o.optInt("failed", 0),
                    bytesSaved = o.optLong("bytesSaved", 0L),
                    summary = o.optString("summary", "")
                )
            }.getOrNull()
        }
}
