package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import java.util.Locale
import com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.vault.VaultNoteMetadata

internal object WebClipperRulesAndListsStore {

    fun addRule(
        context: Context,
        urlContains: String = "",
        tags: List<String> = emptyList(),
        autoPin: Boolean = false,
        trigger: WebClipRuleTrigger = WebClipRuleTrigger.ON_SAVE,
        titleContains: String = "",
        hasTag: String = "",
        clipTypeFilter: String? = null,
        addToListId: String? = null,
        autoArchive: Boolean = false,
        saveOfflineArchive: Boolean = false
    ) {
        val cleanUrl = urlContains.trim().lowercase(Locale.ROOT)
        val cleanTitle = titleContains.trim()
        val cleanHasTag = hasTag.trim().removePrefix("#").lowercase(Locale.ROOT)
        val cleanType = clipTypeFilter?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (cleanUrl.isEmpty() && cleanTitle.isEmpty() && cleanHasTag.isEmpty() && cleanType == null) return
        val rule = WebClipRule(
            urlContains = cleanUrl,
            addTags = tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.distinct(),
            autoPin = autoPin,
            trigger = trigger,
            titleContains = cleanTitle,
            hasTag = cleanHasTag,
            clipTypeFilter = cleanType,
            addToListId = addToListId?.trim()?.takeIf { it.isNotEmpty() },
            autoArchive = autoArchive,
            saveOfflineArchive = saveOfflineArchive
        )
        WebClipperSettingsStore.updateSettings(context) { it.copy(rules = it.rules + rule) }
    }

    fun updateRule(
        context: Context,
        ruleId: String,
        urlContains: String = "",
        tags: List<String> = emptyList(),
        autoPin: Boolean = false,
        trigger: WebClipRuleTrigger = WebClipRuleTrigger.ON_SAVE,
        titleContains: String = "",
        hasTag: String = "",
        clipTypeFilter: String? = null,
        addToListId: String? = null,
        autoArchive: Boolean = false,
        saveOfflineArchive: Boolean = false
    ) {
        val cleanUrl = urlContains.trim().lowercase(Locale.ROOT)
        val cleanTitle = titleContains.trim()
        val cleanHasTag = hasTag.trim().removePrefix("#").lowercase(Locale.ROOT)
        val cleanType = clipTypeFilter?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (cleanUrl.isEmpty() && cleanTitle.isEmpty() && cleanHasTag.isEmpty() && cleanType == null) return
        val updated = WebClipRule(
            id = ruleId,
            urlContains = cleanUrl,
            addTags = tags.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.distinct(),
            autoPin = autoPin,
            trigger = trigger,
            titleContains = cleanTitle,
            hasTag = cleanHasTag,
            clipTypeFilter = cleanType,
            addToListId = addToListId?.trim()?.takeIf { it.isNotEmpty() },
            autoArchive = autoArchive,
            saveOfflineArchive = saveOfflineArchive
        )
        WebClipperSettingsStore.updateSettings(context) { s ->
            s.copy(rules = s.rules.map { if (it.id == ruleId) updated else it })
        }
    }

    fun deleteRule(context: Context, ruleId: String) {
        WebClipperSettingsStore.updateSettings(context) { it.copy(rules = it.rules.filterNot { r -> r.id == ruleId }) }
    }

    fun addList(context: Context, name: String, parentId: String? = null): BookmarkList? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val list = BookmarkList(name = clean, parentId = parentId?.trim()?.takeIf { it.isNotEmpty() })
        WebClipperSettingsStore.updateSettings(context) { it.copy(lists = it.lists + list) }
        return list
    }

    fun updateList(context: Context, listId: String, newName: String, newParentId: String? = null): BookmarkList? {
        val clean = newName.trim()
        if (clean.isEmpty()) return null
        var result: BookmarkList? = null
        WebClipperSettingsStore.updateSettings(context) { s ->
            val descendants = collectListAndDescendantIds(s.lists, listId)
            val safeParent = newParentId?.trim()?.takeIf { it.isNotEmpty() && it !in descendants }
            val nextLists = s.lists.map { item ->
                if (item.id == listId) {
                    val updated = item.copy(name = clean, parentId = safeParent)
                    result = updated
                    updated
                } else {
                    item
                }
            }
            s.copy(lists = nextLists)
        }
        return result
    }

    fun deleteList(context: Context, listId: String) {
        var removedIds: Set<String> = emptySet()
        WebClipperSettingsStore.updateSettings(context) { s ->
            removedIds = collectListAndDescendantIds(s.lists, listId)
            val cleanedRules = s.rules.map { r ->
                if (r.addToListId != null && r.addToListId in removedIds) r.copy(addToListId = null) else r
            }
            s.copy(
                lists = s.lists.filterNot { it.id in removedIds },
                rules = cleanedRules
            )
        }
        if (removedIds.isNotEmpty()) {
            // Strip deleted list IDs from all clips so notes never retain orphaned listIds
            var touched = false
            for (clip in WebClipperStorageDao.listClips(context)) {
                if (clip.listIds.any { it in removedIds }) {
                    val remaining = clip.listIds.filterNot { it in removedIds }
                    WebClipperStorageDao.updateClipMetadata(context, clip.file, notifyListeners = false) { meta ->
                        meta.copy(listIds = remaining)
                    }
                    touched = true
                }
            }
            if (touched) WebClipperStorageDao.notifyClipsChanged()
        }
    }

    fun collectListAndDescendantIds(lists: List<BookmarkList>, rootId: String): Set<String> {
        val result = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(rootId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (result.add(current)) {
                lists.filter { it.parentId == current }.forEach { queue.add(it.id) }
            }
        }
        return result
    }

    fun formatListDisplayPath(lists: List<BookmarkList>, listId: String): String {
        val byId = lists.associateBy { it.id }
        val parts = ArrayList<String>()
        var cursor: BookmarkList? = byId[listId]
        val visited = HashSet<String>()
        while (cursor != null && visited.add(cursor.id)) {
            parts.add(cursor.name)
            cursor = cursor.parentId?.let { byId[it] }
        }
        return parts.asReversed().joinToString(" / ")
    }

    fun addSmartList(
        context: Context,
        name: String,
        query: String = "",
        tag: String? = null,
        clipType: String? = null,
        unreadOnly: Boolean = false,
        pinnedOnly: Boolean = false,
        maxReadingMinutes: Int? = null
    ): SmartBookmarkList? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val smart = SmartBookmarkList(
            name = clean,
            query = query.trim(),
            tag = tag?.trim()?.removePrefix("#")?.takeIf { it.isNotEmpty() },
            clipType = clipType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() },
            unreadOnly = unreadOnly,
            pinnedOnly = pinnedOnly,
            maxReadingMinutes = maxReadingMinutes?.takeIf { it > 0 }
        )
        WebClipperSettingsStore.updateSettings(context) { it.copy(smartLists = it.smartLists + smart) }
        return smart
    }

    fun updateSmartList(
        context: Context,
        smartListId: String,
        name: String,
        query: String = "",
        tag: String? = null,
        clipType: String? = null,
        unreadOnly: Boolean = false,
        pinnedOnly: Boolean = false,
        maxReadingMinutes: Int? = null
    ): SmartBookmarkList? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val updated = SmartBookmarkList(
            id = smartListId,
            name = clean,
            query = query.trim(),
            tag = tag?.trim()?.removePrefix("#")?.takeIf { it.isNotEmpty() },
            clipType = clipType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() },
            unreadOnly = unreadOnly,
            pinnedOnly = pinnedOnly,
            maxReadingMinutes = maxReadingMinutes?.takeIf { it > 0 }
        )
        WebClipperSettingsStore.updateSettings(context) { s ->
            s.copy(smartLists = s.smartLists.map { if (it.id == smartListId) updated else it })
        }
        return updated
    }

    fun deleteSmartList(context: Context, smartListId: String) {
        WebClipperSettingsStore.updateSettings(context) { it.copy(smartLists = it.smartLists.filterNot { sl -> sl.id == smartListId }) }
    }

    fun matchesSmartList(clip: WebClipRecord, smart: SmartBookmarkList): Boolean {
        if (clip.isArchived) return false
        if (smart.unreadOnly && clip.isRead) return false
        if (smart.pinnedOnly && !clip.isPinned) return false
        if (smart.tag != null && clip.tags.none { it.equals(smart.tag, ignoreCase = true) }) return false
        if (smart.clipType != null && !clip.clipType.equals(smart.clipType, ignoreCase = true)) return false
        if (smart.maxReadingMinutes != null && clip.readingMinutes > smart.maxReadingMinutes) return false
        if (smart.query.isNotBlank()) {
            val tokens = smart.query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() }
            val haystack = "${clip.title} ${clip.domain} ${clip.summary.orEmpty()} ${clip.tags.joinToString(" ")}".lowercase(Locale.ROOT)
            if (!tokens.all { haystack.contains(it) }) return false
        }
        return true
    }

    internal fun ruleMatchesValues(
        rule: WebClipRule,
        url: String?,
        title: String,
        tags: Collection<String>,
        clipType: String
    ): Boolean {
        val hasAnyCondition = rule.urlContains.isNotBlank() ||
            rule.titleContains.isNotBlank() ||
            rule.hasTag.isNotBlank() ||
            !rule.clipTypeFilter.isNullOrBlank()
        if (!hasAnyCondition) return false
        if (rule.urlContains.isNotBlank()) {
            val lowerUrl = url.orEmpty().lowercase(Locale.ROOT)
            if (!lowerUrl.contains(rule.urlContains.lowercase(Locale.ROOT))) return false
        }
        if (rule.titleContains.isNotBlank()) {
            if (!title.lowercase(Locale.ROOT).contains(rule.titleContains.lowercase(Locale.ROOT))) return false
        }
        if (rule.hasTag.isNotBlank()) {
            val expectedTag = normalizeBookmarkTag(rule.hasTag) ?: return false
            if (tags.none { normalizeBookmarkTag(it)?.equals(expectedTag, ignoreCase = true) == true }) return false
        }
        if (!rule.clipTypeFilter.isNullOrBlank()) {
            if (!clipType.equals(rule.clipTypeFilter, ignoreCase = true)) return false
        }
        return true
    }

    internal fun applyRulesToMetadata(meta: VaultNoteMetadata, rules: List<WebClipRule>): VaultNoteMetadata {
        var current = meta
        val clipType = meta.clipType ?: if (meta.sourceUrl.isNullOrBlank()) "note" else "link"
        for (rule in rules) {
            if (ruleMatchesValues(rule, current.sourceUrl, current.title, current.tags, clipType)) {
                val nextTags = normalizeBookmarkTags(
                    current.tags + rule.addTags.mapNotNull(::normalizeBookmarkTag)
                )
                val nextLists = rule.addToListId?.takeIf { it.isNotBlank() }?.let { (current.listIds + it).distinct() } ?: current.listIds
                current = current.copy(
                    tags = nextTags,
                    listIds = nextLists,
                    isPinned = if (rule.autoPin) true else current.isPinned,
                    isArchived = if (rule.autoArchive) true else current.isArchived
                )
            }
        }
        return current
    }
}
