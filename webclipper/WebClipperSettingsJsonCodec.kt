package com.amresalehin.emregallery.pkm.webclipper

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal object WebClipperSettingsJsonCodec {

    internal fun serializeRulesJson(rules: List<WebClipRule>): String {
        val arr = JSONArray()
        for (r in rules) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("urlContains", r.urlContains)
                    put("addTags", JSONArray(r.addTags))
                    put("autoPin", r.autoPin)
                    put("trigger", r.trigger.key)
                    if (r.titleContains.isNotBlank()) put("titleContains", r.titleContains)
                    if (r.hasTag.isNotBlank()) put("hasTag", r.hasTag)
                    if (!r.clipTypeFilter.isNullOrBlank()) put("clipTypeFilter", r.clipTypeFilter)
                    if (!r.addToListId.isNullOrBlank()) put("addToListId", r.addToListId)
                    if (r.autoArchive) put("autoArchive", true)
                    if (r.saveOfflineArchive) put("saveOfflineArchive", true)
                }
            )
        }
        return arr.toString()
    }

    internal fun parseRulesJson(raw: String): List<WebClipRule> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val pattern = obj.optString("urlContains").trim()
                val titlePattern = obj.optString("titleContains").trim()
                val hasTag = obj.optString("hasTag").trim()
                val clipTypeFilter = obj.optString("clipTypeFilter").trim().ifEmpty { null }
                if (pattern.isEmpty() && titlePattern.isEmpty() && hasTag.isEmpty() && clipTypeFilter == null) continue
                val tagsArr = obj.optJSONArray("addTags")
                val tags = buildList {
                    if (tagsArr != null) {
                        for (j in 0 until tagsArr.length()) {
                            tagsArr.optString(j)?.trim()?.takeIf { it.isNotEmpty() }?.let(::add)
                        }
                    }
                }
                add(
                    WebClipRule(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "") },
                        urlContains = pattern,
                        addTags = tags,
                        autoPin = obj.optBoolean("autoPin", false),
                        trigger = WebClipRuleTrigger.fromKey(obj.optString("trigger")),
                        titleContains = titlePattern,
                        hasTag = hasTag,
                        clipTypeFilter = clipTypeFilter,
                        addToListId = obj.optString("addToListId").trim().ifEmpty { null },
                        autoArchive = obj.optBoolean("autoArchive", false),
                        saveOfflineArchive = obj.optBoolean("saveOfflineArchive", false)
                    )
                )
            }
        }
    }.getOrElse { WebClipperSettings.defaultRules() }

    internal fun serializeListsJson(lists: List<BookmarkList>): String {
        val arr = JSONArray()
        for (l in lists) {
            arr.put(
                JSONObject().apply {
                    put("id", l.id)
                    put("name", l.name)
                    if (!l.parentId.isNullOrBlank()) put("parentId", l.parentId)
                }
            )
        }
        return arr.toString()
    }

    internal fun parseListsJson(raw: String): List<BookmarkList> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                if (name.isEmpty()) continue
                add(
                    BookmarkList(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "") },
                        name = name,
                        parentId = obj.optString("parentId").trim().ifEmpty { null }
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    internal fun serializeSmartListsJson(smartLists: List<SmartBookmarkList>): String {
        val arr = JSONArray()
        for (s in smartLists) {
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    if (s.query.isNotBlank()) put("query", s.query)
                    if (!s.tag.isNullOrBlank()) put("tag", s.tag)
                    if (!s.clipType.isNullOrBlank()) put("clipType", s.clipType)
                    if (s.unreadOnly) put("unreadOnly", true)
                    if (s.pinnedOnly) put("pinnedOnly", true)
                    s.maxReadingMinutes?.let { put("maxReadingMinutes", it) }
                }
            )
        }
        return arr.toString()
    }

    internal fun parseSmartListsJson(raw: String): List<SmartBookmarkList> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                if (name.isEmpty()) continue
                val maxMin = obj.optInt("maxReadingMinutes", 0).takeIf { it > 0 }
                add(
                    SmartBookmarkList(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString().replace("-", "") },
                        name = name,
                        query = obj.optString("query").trim(),
                        tag = obj.optString("tag").trim().ifEmpty { null },
                        clipType = obj.optString("clipType").trim().ifEmpty { null },
                        unreadOnly = obj.optBoolean("unreadOnly", false),
                        pinnedOnly = obj.optBoolean("pinnedOnly", false),
                        maxReadingMinutes = maxMin
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

}
