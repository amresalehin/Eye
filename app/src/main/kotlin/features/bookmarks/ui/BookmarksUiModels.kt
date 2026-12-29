package com.amresalehin.emre.bookmarks

import com.amresalehin.emre.notes.TagSourceFilter
import java.util.Locale

internal enum class BookmarkLayoutMode {
    LIST,
    GRID,
    MOSAIC
}

internal enum class BookmarkTab {
    HOME,
    TAGS,
    BIN,
    SETTINGS
}

internal data class BookmarkTagTreeNode(
    val fullPath: String,
    val name: String,
    val depth: Int,
    val totalCount: Int,
    val latestMillis: Long,
    val previewThumbnail: String?,
    val isAiOnly: Boolean,
    val hasCustom: Boolean,
    val hasAi: Boolean,
    val children: List<BookmarkTagTreeNode>
)

internal fun buildBookmarkTagTree(
    clips: List<WebClipRecord>,
    sourceFilter: TagSourceFilter,
    sortOrder: String
): List<BookmarkTagTreeNode> {
    class MutableNode(
        val fullPath: String,
        val name: String,
        val depth: Int,
        var hasCustom: Boolean = false,
        var hasAi: Boolean = false
    ) {
        val directClips = LinkedHashMap<String, WebClipRecord>()
        val children = LinkedHashMap<String, MutableNode>()
    }

    val roots = LinkedHashMap<String, MutableNode>()
    fun insert(rawTag: String, clip: WebClipRecord, isAi: Boolean) {
        val clean = rawTag.trim().trimStart('#').trim('/')
        if (clean.isEmpty()) return
        val segments = clean.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return
        var currentMap = roots
        var pathAcc = ""
        segments.forEachIndexed { idx, segment ->
            pathAcc = if (pathAcc.isEmpty()) segment else "$pathAcc/$segment"
            val key = segment.lowercase(Locale.ROOT)
            val node = currentMap.getOrPut(key) {
                MutableNode(fullPath = pathAcc, name = segment, depth = idx)
            }
            if (isAi) node.hasAi = true else node.hasCustom = true
            if (idx == segments.lastIndex) {
                node.directClips[clip.file.absolutePath] = clip
            }
            currentMap = node.children
        }
    }

    clips.filterNot { it.isArchived }.forEach { clip ->
        val aiSet = clip.aiTags.map { it.trim().trimStart('#').lowercase(Locale.ROOT) }.toSet()
        clip.tags.forEach { raw ->
            val key = raw.trim().trimStart('#').lowercase(Locale.ROOT)
            val isAi = key in aiSet
            val include = when (sourceFilter) {
                TagSourceFilter.ALL -> true
                TagSourceFilter.CUSTOM -> !isAi
                TagSourceFilter.AI -> isAi
            }
            if (include) insert(raw, clip, isAi)
        }
    }

    fun sortNodes(nodes: List<BookmarkTagTreeNode>): List<BookmarkTagTreeNode> {
        val byName = compareBy<BookmarkTagTreeNode> { it.name.lowercase(Locale.ROOT) }
        val sorted = when (sortOrder) {
            "name_asc" -> nodes.sortedWith(byName)
            "name_desc" -> nodes.sortedWith(compareByDescending<BookmarkTagTreeNode> { it.name.lowercase(Locale.ROOT) })
            "newest" -> nodes.sortedWith(compareByDescending<BookmarkTagTreeNode> { it.latestMillis }.then(byName))
            "fewest_items" -> nodes.sortedWith(compareBy<BookmarkTagTreeNode> { it.totalCount }.then(byName))
            else -> nodes.sortedWith(compareByDescending<BookmarkTagTreeNode> { it.totalCount }.then(byName))
        }
        return sorted.map { if (it.children.isEmpty()) it else it.copy(children = sortNodes(it.children)) }
    }

    fun freeze(node: MutableNode): Pair<BookmarkTagTreeNode, Map<String, WebClipRecord>> {
        val allClips = LinkedHashMap(node.directClips)
        val frozenChildren = node.children.values.map { child ->
            val (frozen, childClips) = freeze(child)
            allClips.putAll(childClips)
            frozen
        }
        var latestTs = 0L
        var previewThumb: String? = null
        allClips.values.forEach { c ->
            if (c.createdMillis >= latestTs) {
                latestTs = c.createdMillis
                if (!c.thumbnailUrl.isNullOrBlank()) previewThumb = c.thumbnailUrl
            }
        }
        if (previewThumb == null) {
            previewThumb = allClips.values.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl
        }
        val sortedChildren = sortNodes(frozenChildren)
        val hasCustom = node.hasCustom || sortedChildren.any { it.hasCustom }
        val hasAi = node.hasAi || sortedChildren.any { it.hasAi }
        return BookmarkTagTreeNode(
            fullPath = node.fullPath,
            name = node.name,
            depth = node.depth,
            totalCount = allClips.size,
            latestMillis = latestTs,
            previewThumbnail = previewThumb,
            isAiOnly = hasAi && !hasCustom,
            hasCustom = hasCustom,
            hasAi = hasAi,
            children = sortedChildren
        ) to allClips
    }

    return sortNodes(roots.values.map { freeze(it).first })
}

internal fun filterBookmarkTagTree(
    nodes: List<BookmarkTagTreeNode>,
    query: String
): List<BookmarkTagTreeNode> {
    val q = query.trim().lowercase(Locale.ROOT)
    if (q.isEmpty()) return nodes
    return nodes.mapNotNull { node ->
        val selfMatches = node.name.lowercase(Locale.ROOT).contains(q) ||
            node.fullPath.lowercase(Locale.ROOT).contains(q)
        val matchedChildren = filterBookmarkTagTree(node.children, q)
        when {
            selfMatches -> node
            matchedChildren.isNotEmpty() -> node.copy(children = matchedChildren)
            else -> null
        }
    }
}

internal fun flattenBookmarkTagTree(
    roots: List<BookmarkTagTreeNode>,
    expandedPaths: Set<String>,
    forceExpand: Boolean
): List<BookmarkTagTreeNode> {
    val out = ArrayList<BookmarkTagTreeNode>()
    fun walk(n: BookmarkTagTreeNode) {
        out += n
        if (n.children.isNotEmpty() && (forceExpand || n.fullPath in expandedPaths)) {
            n.children.forEach(::walk)
        }
    }
    roots.forEach(::walk)
    return out
}

private val BARE_DOMAIN_URL_REGEX = Regex(
    "^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)*\\.[a-zA-Z]{2,24}(:\\d+)?(/.*)?$"
)

internal fun extractSavableUrlOrNull(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
        val afterScheme = trimmed.substringAfter("://")
        val host = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        return if (host.contains('.') || host.equals("localhost", ignoreCase = true)) trimmed else null
    }
    if (trimmed.startsWith("www.", ignoreCase = true) && trimmed.indexOf('.', startIndex = 4) > 4) {
        return "https://$trimmed"
    }
    if (BARE_DOMAIN_URL_REGEX.matches(trimmed)) {
        return "https://$trimmed"
    }
    return null
}

internal fun computeBookmarkTagFilterPills(
    clips: List<WebClipRecord>,
    trashedClips: List<WebClipRecord>,
    activeFilter: String
): List<Pair<String, Int>> {
    val sourceClips = when (activeFilter) {
        "Archived" -> clips.filter { it.isArchived }
        "Trash" -> trashedClips
        else -> clips.filterNot { it.isArchived }
    }
    val counts = LinkedHashMap<String, Pair<String, Int>>()
    sourceClips.forEach { clip ->
        normalizeBookmarkTags(clip.tags).forEach { tag ->
            val key = tag.lowercase(Locale.ROOT)
            val current = counts[key]
            counts[key] = (current?.first ?: tag) to ((current?.second ?: 0) + 1)
        }
    }
    return counts.values.sortedWith(
        compareByDescending<Pair<String, Int>> { it.second }
            .thenBy { it.first.lowercase(Locale.ROOT) }
    )
}

internal fun computeBookmarkFilterPills(
    clips: List<WebClipRecord>,
    allHighlights: List<ClipHighlight>,
    lists: List<BookmarkList>,
    smartLists: List<SmartBookmarkList>
): List<Pair<String, Int>> {
    val activeClips = clips.filterNot { it.isArchived }
    val unreadCount = activeClips.count { !it.isRead }
    val pinnedCount = activeClips.count { it.isPinned }
    val videoCount = activeClips.count { it.isVideo }
    val noteCount = activeClips.count { it.clipType.equals("note", ignoreCase = true) }
    val imageCount = activeClips.count { it.clipType.equals("image", ignoreCase = true) }
    val pdfCount = activeClips.count { it.clipType.equals("pdf", ignoreCase = true) }
    val failedCount = activeClips.count {
        it.clipStatus.equals("failed", ignoreCase = true) ||
            it.clipStatus.equals("partial", ignoreCase = true) ||
            it.clipStatus.equals("pending", ignoreCase = true)
    }
    val archivedCount = clips.count { it.isArchived }
    return buildList {
        add("All" to activeClips.size)
        if (unreadCount > 0) add("Unread" to unreadCount)
        if (allHighlights.isNotEmpty()) add("Highlights" to allHighlights.size)
        if (pinnedCount > 0) add("Pinned" to pinnedCount)
        if (noteCount > 0) add("Notes" to noteCount)
        if (imageCount > 0) add("Images" to imageCount)
        if (pdfCount > 0) add("PDFs" to pdfCount)
        if (videoCount > 0) add("Videos" to videoCount)
        if (failedCount > 0) add("Failed" to failedCount)
        lists.forEach { list ->
            val targetIds = WebClipperEngine.collectListAndDescendantIds(lists, list.id)
            val count = activeClips.count { c -> c.listIds.any { it in targetIds } }
            val pathLabel = WebClipperEngine.formatListDisplayPath(lists, list.id)
            add("list:${list.id}|$pathLabel" to count)
        }
        smartLists.forEach { smart ->
            val count = activeClips.count { WebClipperEngine.matchesSmartList(it, smart) }
            add("smart:${smart.id}|✦ ${smart.name}" to count)
        }
        if (archivedCount > 0) add("Archived" to archivedCount)
    }
}

internal fun scopeBookmarksForFilter(
    clips: List<WebClipRecord>,
    trashedClips: List<WebClipRecord>,
    activeFilter: String,
    activeTagFilter: String?,
    lists: List<BookmarkList>,
    smartLists: List<SmartBookmarkList>
): List<WebClipRecord> {
    val baseScoped = when {
        activeFilter == "All" -> clips.filterNot { it.isArchived }
        activeFilter == "Unread" -> clips.filter { !it.isRead && !it.isArchived }
        activeFilter == "Pinned" -> clips.filter { it.isPinned && !it.isArchived }
        activeFilter == "Notes" -> clips.filter { it.clipType.equals("note", ignoreCase = true) && !it.isArchived }
        activeFilter == "Images" -> clips.filter { it.clipType.equals("image", ignoreCase = true) && !it.isArchived }
        activeFilter == "PDFs" -> clips.filter { it.clipType.equals("pdf", ignoreCase = true) && !it.isArchived }
        activeFilter == "Videos" -> clips.filter { it.isVideo && !it.isArchived }
        activeFilter == "Failed" -> clips.filter {
            !it.isArchived && (
                it.clipStatus.equals("failed", ignoreCase = true) ||
                    it.clipStatus.equals("partial", ignoreCase = true) ||
                    it.clipStatus.equals("pending", ignoreCase = true)
                )
        }
        activeFilter == "Archived" -> clips.filter { it.isArchived }
        activeFilter == "Trash" -> trashedClips
        activeFilter.startsWith("list:") -> {
            val listId = activeFilter.removePrefix("list:").substringBefore('|')
            val targetIds = WebClipperEngine.collectListAndDescendantIds(lists, listId)
            clips.filter { c -> !c.isArchived && c.listIds.any { it in targetIds } }
        }
        activeFilter.startsWith("smart:") -> {
            val smartId = activeFilter.removePrefix("smart:").substringBefore('|')
            val smart = smartLists.firstOrNull { it.id == smartId }
            if (smart != null) clips.filter { WebClipperEngine.matchesSmartList(it, smart) } else emptyList()
        }
        else -> emptyList()
    }
    return activeTagFilter?.let { tag ->
        baseScoped.filter { clip ->
            clip.tags.any { normalizeBookmarkTag(it)?.equals(tag, ignoreCase = true) == true }
        }
    } ?: baseScoped
}

internal fun sortBookmarkSearchResults(
    matched: List<Pair<WebClipRecord, String?>>,
    searchQuery: String,
    sortOrder: String
): List<Pair<WebClipRecord, String?>> {
    if (searchQuery.isNotBlank() && sortOrder == "Relevance") {
        return matched
    }
    return when (sortOrder) {
        "Oldest" -> matched.sortedWith(
            compareByDescending<Pair<WebClipRecord, String?>> { it.first.isPinned }
                .thenBy { it.first.createdMillis }
        )
        "Unread First" -> matched.sortedWith(
            compareBy<Pair<WebClipRecord, String?>> { it.first.isRead }
                .thenByDescending { it.first.createdMillis }
        )
        "Shortest Read" -> matched.sortedWith(
            compareBy<Pair<WebClipRecord, String?>> { it.first.readingMinutes }
                .thenByDescending { it.first.createdMillis }
        )
        "Longest Read" -> matched.sortedWith(
            compareByDescending<Pair<WebClipRecord, String?>> { it.first.readingMinutes }
                .thenByDescending { it.first.createdMillis }
        )
        "Title A–Z" -> matched.sortedWith(
            compareByDescending<Pair<WebClipRecord, String?>> { it.first.isPinned }
                .thenBy { it.first.title.lowercase() }
        )
        else -> matched.sortedWith(
            compareByDescending<Pair<WebClipRecord, String?>> { it.first.isPinned }
                .thenByDescending { it.first.createdMillis }
        )
    }
}
