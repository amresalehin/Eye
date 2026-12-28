package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.vault.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.vault.VaultNoteMetadata

internal object WebClipperSettingsStore {

    private const val PREFS_NAME = "emre_web_clipper_prefs"
    private const val KEY_DUPLICATE_POLICY = "duplicate_policy"
    private const val KEY_SEARCH_MODE = "search_mode"
    private const val KEY_AUTO_AI = "auto_ai_enrichment"
    private const val KEY_AI_ENRICHMENT_SYSTEM_PROMPT = "ai_enrichment_system_prompt"
    private const val KEY_AI_ENRICHMENT_PROMPT = "ai_enrichment_prompt"
    private const val KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE = "ai_enrichment_final_prompt_override"
    private const val KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS = "ai_enrichment_include_existing_tags"
    private const val KEY_AI_ENRICHMENT_TIMEOUT_MS = "ai_enrichment_timeout_ms"
    private const val KEY_AI_ENRICHMENT_TEMPERATURE = "ai_enrichment_temperature"
    private const val KEY_AI_ENRICHMENT_MAX_TOKENS = "ai_enrichment_max_tokens"
    private const val KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS = "ai_enrichment_max_excerpt_chars"
    private const val KEY_AI_ENRICHMENT_MAX_TAGS = "ai_enrichment_max_tags"
    private const val KEY_BOOKMARK_CATEGORY_MIGRATION = "bookmark_category_migration_v1"
    private const val KEY_SAVE_ARCHIVE = "save_offline_archive"
    private const val KEY_DOWNLOAD_IMAGES_OFFLINE = "download_images_offline"
    private const val KEY_AUTO_ARCHIVE_ON_READ = "auto_archive_on_read"
    private const val KEY_USE_BROWSER_COOKIES = "use_browser_cookies"
    private const val KEY_RULES_JSON = "auto_rules_json"
    private const val KEY_LISTS_JSON = "bookmark_lists_json"
    private const val KEY_SMART_LISTS_JSON = "bookmark_smart_lists_json"
    private const val KEY_READER_FONT = "reader_font"
    private const val KEY_READER_FONT_SIZE = "reader_font_size"
    private const val KEY_READER_LINE_HEIGHT = "reader_line_height"
    private const val KEY_READER_THEME = "reader_theme"

    private val _settingsFlow = MutableStateFlow(WebClipperSettings())
    val settingsFlow: StateFlow<WebClipperSettings> = _settingsFlow.asStateFlow()

    private val _readerPrefsFlow = MutableStateFlow(ReaderTypographyPrefs())
    val readerPrefsFlow: StateFlow<ReaderTypographyPrefs> = _readerPrefsFlow.asStateFlow()

    @Volatile
    private var settingsInitialized = false

    @Volatile
    private var readerPrefsInitialized = false

    private const val VAULT_CONFIG_FILENAME = ".web_clipper_config.json"

    private fun resolveVaultConfigFile(context: Context): File {
        val dir = File(KnowledgeVaultManager.resolveVaultRoot(context.applicationContext), "clips")
        return File(dir, VAULT_CONFIG_FILENAME)
    }

    private fun readVaultConfigJson(context: Context): JSONObject? {
        return runCatching {
            val file = resolveVaultConfigFile(context)
            if (!file.exists() || !file.isFile) return null
            val raw = file.readText(Charsets.UTF_8).trim()
            if (raw.isEmpty()) null else JSONObject(raw)
        }.getOrNull()
    }

    private fun writeVaultConfig(context: Context, settings: WebClipperSettings, readerPrefs: ReaderTypographyPrefs) {
        runCatching {
            val file = resolveVaultConfigFile(context)
            file.parentFile?.mkdirs()
            val root = JSONObject().apply {
                put("version", 1)
                put(KEY_DUPLICATE_POLICY, settings.duplicatePolicy.key)
                put(KEY_SEARCH_MODE, settings.searchMode.key)
                put(KEY_AUTO_AI, settings.autoAiEnrichment)
                put(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, settings.aiEnrichmentSystemPrompt)
                put(KEY_AI_ENRICHMENT_PROMPT, settings.aiEnrichmentPrompt)
                put(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE, settings.aiEnrichmentFinalPromptOverride)
                put(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS, settings.aiEnrichmentIncludeExistingTags)
                put(KEY_AI_ENRICHMENT_TIMEOUT_MS, settings.aiEnrichmentTimeoutMs)
                put(KEY_AI_ENRICHMENT_TEMPERATURE, settings.aiEnrichmentTemperature.toDouble())
                put(KEY_AI_ENRICHMENT_MAX_TOKENS, settings.aiEnrichmentMaxTokens)
                put(KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS, settings.aiEnrichmentMaxExcerptChars)
                put(KEY_AI_ENRICHMENT_MAX_TAGS, settings.aiEnrichmentMaxTags)
                put(KEY_SAVE_ARCHIVE, settings.saveOfflineArchive)
                put(KEY_DOWNLOAD_IMAGES_OFFLINE, settings.downloadImagesOffline)
                put(KEY_AUTO_ARCHIVE_ON_READ, settings.autoArchiveOnRead)
                put(KEY_USE_BROWSER_COOKIES, settings.useBrowserCookies)
                put(KEY_RULES_JSON, JSONArray(serializeRulesJson(settings.rules)))
                put(KEY_LISTS_JSON, JSONArray(serializeListsJson(settings.lists)))
                put(KEY_SMART_LISTS_JSON, JSONArray(serializeSmartListsJson(settings.smartLists)))
                put(KEY_READER_FONT, readerPrefs.font.key)
                put(KEY_READER_FONT_SIZE, readerPrefs.fontSizeSp.toDouble())
                put(KEY_READER_LINE_HEIGHT, readerPrefs.lineHeightMultiplier.toDouble())
                put(KEY_READER_THEME, readerPrefs.theme.key)
            }
            val tmp = File(file.parentFile, "$VAULT_CONFIG_FILENAME.tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun getSettings(context: Context): WebClipperSettings {
        if (!settingsInitialized) {
            synchronized(this) {
                if (!settingsInitialized) {
                    val appCtx = context.applicationContext
                    val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val vaultCfg = readVaultConfigJson(appCtx)

                    val prefsHasState = prefs.contains(KEY_RULES_JSON) || prefs.contains(KEY_LISTS_JSON) || prefs.contains(KEY_SMART_LISTS_JSON)
                    val rulesRaw = prefs.getString(KEY_RULES_JSON, null)
                        ?: vaultCfg?.optJSONArray(KEY_RULES_JSON)?.toString()
                    val rules = if (rulesRaw == null) WebClipperSettings.defaultRules() else parseRulesJson(rulesRaw)
                    val listsRaw = prefs.getString(KEY_LISTS_JSON, null)
                        ?: vaultCfg?.optJSONArray(KEY_LISTS_JSON)?.toString()
                    val lists = listsRaw?.let(::parseListsJson).orEmpty()
                    val smartRaw = prefs.getString(KEY_SMART_LISTS_JSON, null)
                        ?: vaultCfg?.optJSONArray(KEY_SMART_LISTS_JSON)?.toString()
                    val smartLists = smartRaw?.let(::parseSmartListsJson).orEmpty()

                    val loaded = WebClipperSettings(
                        duplicatePolicy = DuplicateClipPolicy.fromKey(
                            prefs.getString(KEY_DUPLICATE_POLICY, null)
                                ?: vaultCfg?.optString(KEY_DUPLICATE_POLICY)?.takeIf { it.isNotBlank() }
                        ),
                        searchMode = BookmarkSearchMode.fromKey(
                            prefs.getString(KEY_SEARCH_MODE, null)
                                ?: vaultCfg?.optString(KEY_SEARCH_MODE)?.takeIf { it.isNotBlank() }
                        ),
                        autoAiEnrichment = if (prefs.contains(KEY_AUTO_AI)) prefs.getBoolean(KEY_AUTO_AI, true) else vaultCfg?.optBoolean(KEY_AUTO_AI, true) ?: true,
                        aiEnrichmentSystemPrompt = when {
                            prefs.contains(KEY_AI_ENRICHMENT_SYSTEM_PROMPT) ->
                                prefs.getString(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT)
                                    ?: DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                            vaultCfg?.has(KEY_AI_ENRICHMENT_SYSTEM_PROMPT) == true ->
                                vaultCfg.optString(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT)
                            else -> DEFAULT_BOOKMARK_ENRICHMENT_SYSTEM_PROMPT
                        },
                        aiEnrichmentPrompt = normalizeBookmarkAiEnrichmentPrompt(
                            prefs.getString(KEY_AI_ENRICHMENT_PROMPT, null)
                                ?: vaultCfg?.optString(KEY_AI_ENRICHMENT_PROMPT)?.takeIf { it.isNotBlank() }
                        ),
                        aiEnrichmentFinalPromptOverride = (
                            prefs.getString(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE, null)
                                ?: vaultCfg?.optString(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE)
                            )?.trim().orEmpty(),
                        aiEnrichmentIncludeExistingTags = if (prefs.contains(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS)) {
                            prefs.getBoolean(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS, false)
                        } else {
                            vaultCfg?.optBoolean(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS, false) ?: false
                        },
                        aiEnrichmentTimeoutMs = if (prefs.contains(KEY_AI_ENRICHMENT_TIMEOUT_MS)) {
                            prefs.getLong(KEY_AI_ENRICHMENT_TIMEOUT_MS, DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS)
                        } else {
                            vaultCfg?.optLong(KEY_AI_ENRICHMENT_TIMEOUT_MS, DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS)
                                ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_TIMEOUT_MS
                        },
                        aiEnrichmentTemperature = if (prefs.contains(KEY_AI_ENRICHMENT_TEMPERATURE)) {
                            prefs.getFloat(KEY_AI_ENRICHMENT_TEMPERATURE, DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE)
                        } else {
                            vaultCfg?.optDouble(
                                KEY_AI_ENRICHMENT_TEMPERATURE,
                                DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE.toDouble()
                            )?.toFloat() ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_TEMPERATURE
                        },
                        aiEnrichmentMaxTokens = if (prefs.contains(KEY_AI_ENRICHMENT_MAX_TOKENS)) {
                            prefs.getInt(KEY_AI_ENRICHMENT_MAX_TOKENS, DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS)
                        } else {
                            vaultCfg?.optInt(KEY_AI_ENRICHMENT_MAX_TOKENS, DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS)
                                ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TOKENS
                        },
                        aiEnrichmentMaxExcerptChars = if (prefs.contains(KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS)) {
                            prefs.getInt(
                                KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS,
                                DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS
                            )
                        } else {
                            vaultCfg?.optInt(
                                KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS,
                                DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS
                            ) ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_EXCERPT_CHARS
                        },
                        aiEnrichmentMaxTags = if (prefs.contains(KEY_AI_ENRICHMENT_MAX_TAGS)) {
                            prefs.getInt(KEY_AI_ENRICHMENT_MAX_TAGS, DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS)
                        } else {
                            vaultCfg?.optInt(KEY_AI_ENRICHMENT_MAX_TAGS, DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS)
                                ?: DEFAULT_BOOKMARK_AI_ENRICHMENT_MAX_TAGS
                        },
                        saveOfflineArchive = if (prefs.contains(KEY_SAVE_ARCHIVE)) prefs.getBoolean(KEY_SAVE_ARCHIVE, false) else vaultCfg?.optBoolean(KEY_SAVE_ARCHIVE, false) ?: false,
                        downloadImagesOffline = if (prefs.contains(KEY_DOWNLOAD_IMAGES_OFFLINE)) prefs.getBoolean(KEY_DOWNLOAD_IMAGES_OFFLINE, true) else vaultCfg?.optBoolean(KEY_DOWNLOAD_IMAGES_OFFLINE, true) ?: true,
                        autoArchiveOnRead = if (prefs.contains(KEY_AUTO_ARCHIVE_ON_READ)) prefs.getBoolean(KEY_AUTO_ARCHIVE_ON_READ, false) else vaultCfg?.optBoolean(KEY_AUTO_ARCHIVE_ON_READ, false) ?: false,
                        useBrowserCookies = if (prefs.contains(KEY_USE_BROWSER_COOKIES)) prefs.getBoolean(KEY_USE_BROWSER_COOKIES, true) else vaultCfg?.optBoolean(KEY_USE_BROWSER_COOKIES, true) ?: true,
                        rules = rules,
                        lists = lists,
                        smartLists = smartLists
                    )
                    val normalizedLoaded = normalizeBookmarkAiSettings(loaded)
                    _settingsFlow.value = normalizedLoaded
                    if (!prefsHasState && vaultCfg != null) {
                        // Hydrate local prefs from restored vault config
                        prefs.edit()
                            .putString(KEY_DUPLICATE_POLICY, loaded.duplicatePolicy.key)
                            .putString(KEY_SEARCH_MODE, loaded.searchMode.key)
                            .putBoolean(KEY_AUTO_AI, normalizedLoaded.autoAiEnrichment)
                            .putString(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, normalizedLoaded.aiEnrichmentSystemPrompt)
                            .putString(KEY_AI_ENRICHMENT_PROMPT, normalizedLoaded.aiEnrichmentPrompt)
                            .putString(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE, normalizedLoaded.aiEnrichmentFinalPromptOverride)
                            .putLong(KEY_AI_ENRICHMENT_TIMEOUT_MS, normalizedLoaded.aiEnrichmentTimeoutMs)
                            .putFloat(KEY_AI_ENRICHMENT_TEMPERATURE, normalizedLoaded.aiEnrichmentTemperature)
                            .putInt(KEY_AI_ENRICHMENT_MAX_TOKENS, normalizedLoaded.aiEnrichmentMaxTokens)
                            .putInt(KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS, normalizedLoaded.aiEnrichmentMaxExcerptChars)
                            .putInt(KEY_AI_ENRICHMENT_MAX_TAGS, normalizedLoaded.aiEnrichmentMaxTags)
                            .putBoolean(KEY_SAVE_ARCHIVE, normalizedLoaded.saveOfflineArchive)
                            .putBoolean(KEY_DOWNLOAD_IMAGES_OFFLINE, loaded.downloadImagesOffline)
                            .putBoolean(KEY_AUTO_ARCHIVE_ON_READ, loaded.autoArchiveOnRead)
                            .putBoolean(KEY_USE_BROWSER_COOKIES, loaded.useBrowserCookies)
                            .putString(KEY_RULES_JSON, serializeRulesJson(loaded.rules))
                            .putString(KEY_LISTS_JSON, serializeListsJson(loaded.lists))
                            .putString(KEY_SMART_LISTS_JSON, serializeSmartListsJson(loaded.smartLists))
                            .apply()
                    }
                    if (prefs.getString(KEY_AI_ENRICHMENT_PROMPT, null) != loaded.aiEnrichmentPrompt) {
                        prefs.edit().putString(KEY_AI_ENRICHMENT_PROMPT, normalizedLoaded.aiEnrichmentPrompt).apply()
                    }
                    settingsInitialized = true
                }
            }
        }
        return _settingsFlow.value
    }

    fun updateSettings(context: Context, update: (WebClipperSettings) -> WebClipperSettings): WebClipperSettings {
        val current = getSettings(context)
        val next = normalizeBookmarkAiSettings(
            update(current).let { updated ->
                updated.copy(aiEnrichmentPrompt = normalizeBookmarkAiEnrichmentPrompt(updated.aiEnrichmentPrompt))
            }
        )
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_DUPLICATE_POLICY, next.duplicatePolicy.key)
            .putString(KEY_SEARCH_MODE, next.searchMode.key)
            .putBoolean(KEY_AUTO_AI, next.autoAiEnrichment)
            .putString(KEY_AI_ENRICHMENT_SYSTEM_PROMPT, next.aiEnrichmentSystemPrompt)
            .putString(KEY_AI_ENRICHMENT_PROMPT, next.aiEnrichmentPrompt)
            .putString(KEY_AI_ENRICHMENT_FINAL_PROMPT_OVERRIDE, next.aiEnrichmentFinalPromptOverride.trim())
            .putBoolean(KEY_AI_ENRICHMENT_INCLUDE_EXISTING_TAGS, next.aiEnrichmentIncludeExistingTags)
            .putLong(KEY_AI_ENRICHMENT_TIMEOUT_MS, next.aiEnrichmentTimeoutMs)
            .putFloat(KEY_AI_ENRICHMENT_TEMPERATURE, next.aiEnrichmentTemperature)
            .putInt(KEY_AI_ENRICHMENT_MAX_TOKENS, next.aiEnrichmentMaxTokens)
            .putInt(KEY_AI_ENRICHMENT_MAX_EXCERPT_CHARS, next.aiEnrichmentMaxExcerptChars)
            .putInt(KEY_AI_ENRICHMENT_MAX_TAGS, next.aiEnrichmentMaxTags)
            .putBoolean(KEY_SAVE_ARCHIVE, next.saveOfflineArchive)
            .putBoolean(KEY_DOWNLOAD_IMAGES_OFFLINE, next.downloadImagesOffline)
            .putBoolean(KEY_AUTO_ARCHIVE_ON_READ, next.autoArchiveOnRead)
            .putBoolean(KEY_USE_BROWSER_COOKIES, next.useBrowserCookies)
            .putString(KEY_RULES_JSON, serializeRulesJson(next.rules))
            .putString(KEY_LISTS_JSON, serializeListsJson(next.lists))
            .putString(KEY_SMART_LISTS_JSON, serializeSmartListsJson(next.smartLists))
            .apply()
        _settingsFlow.value = next
        settingsInitialized = true
        writeVaultConfig(appCtx, next, getReaderTypographyPrefs(appCtx))
        return next
    }

    fun getReaderTypographyPrefs(context: Context): ReaderTypographyPrefs {
        if (!readerPrefsInitialized) {
            synchronized(this) {
                if (!readerPrefsInitialized) {
                    val appCtx = context.applicationContext
                    val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val vaultCfg = readVaultConfigJson(appCtx)
                    val fontKey = prefs.getString(KEY_READER_FONT, null)
                        ?: vaultCfg?.optString(KEY_READER_FONT)?.takeIf { it.isNotBlank() }
                    val fontSize = if (prefs.contains(KEY_READER_FONT_SIZE)) {
                        prefs.getFloat(KEY_READER_FONT_SIZE, 16f)
                    } else {
                        vaultCfg?.optDouble(KEY_READER_FONT_SIZE, 16.0)?.toFloat() ?: 16f
                    }
                    val lineHeight = if (prefs.contains(KEY_READER_LINE_HEIGHT)) {
                        prefs.getFloat(KEY_READER_LINE_HEIGHT, 1.55f)
                    } else {
                        vaultCfg?.optDouble(KEY_READER_LINE_HEIGHT, 1.55)?.toFloat() ?: 1.55f
                    }
                    val themeKey = prefs.getString(KEY_READER_THEME, null)
                        ?: vaultCfg?.optString(KEY_READER_THEME)?.takeIf { it.isNotBlank() }
                    _readerPrefsFlow.value = ReaderTypographyPrefs(
                        font = ReaderFontOption.fromKey(fontKey),
                        fontSizeSp = fontSize.coerceIn(13f, 24f),
                        lineHeightMultiplier = lineHeight.coerceIn(1.25f, 2.0f),
                        theme = ReaderThemeOption.fromKey(themeKey)
                    )
                    readerPrefsInitialized = true
                }
            }
        }
        return _readerPrefsFlow.value
    }

    fun updateReaderTypographyPrefs(
        context: Context,
        update: (ReaderTypographyPrefs) -> ReaderTypographyPrefs
    ): ReaderTypographyPrefs {
        val current = getReaderTypographyPrefs(context)
        val next = update(current).let {
            it.copy(
                fontSizeSp = it.fontSizeSp.coerceIn(13f, 24f),
                lineHeightMultiplier = it.lineHeightMultiplier.coerceIn(1.25f, 2.0f)
            )
        }
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_READER_FONT, next.font.key)
            .putFloat(KEY_READER_FONT_SIZE, next.fontSizeSp)
            .putFloat(KEY_READER_LINE_HEIGHT, next.lineHeightMultiplier)
            .putString(KEY_READER_THEME, next.theme.key)
            .apply()
        _readerPrefsFlow.value = next
        readerPrefsInitialized = true
        if (settingsInitialized) {
            writeVaultConfig(appCtx, _settingsFlow.value, next)
        }
        return next
    }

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
        updateSettings(context) { it.copy(rules = it.rules + rule) }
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
        updateSettings(context) { s ->
            s.copy(rules = s.rules.map { if (it.id == ruleId) updated else it })
        }
    }

    fun deleteRule(context: Context, ruleId: String) {
        updateSettings(context) { it.copy(rules = it.rules.filterNot { r -> r.id == ruleId }) }
    }

    fun addList(context: Context, name: String, parentId: String? = null): BookmarkList? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val list = BookmarkList(name = clean, parentId = parentId?.trim()?.takeIf { it.isNotEmpty() })
        updateSettings(context) { it.copy(lists = it.lists + list) }
        return list
    }

    fun updateList(context: Context, listId: String, newName: String, newParentId: String? = null): BookmarkList? {
        val clean = newName.trim()
        if (clean.isEmpty()) return null
        var result: BookmarkList? = null
        updateSettings(context) { s ->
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
        updateSettings(context) { s ->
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
        updateSettings(context) { it.copy(smartLists = it.smartLists + smart) }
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
        updateSettings(context) { s ->
            s.copy(smartLists = s.smartLists.map { if (it.id == smartListId) updated else it })
        }
        return updated
    }

    fun deleteSmartList(context: Context, smartListId: String) {
        updateSettings(context) { it.copy(smartLists = it.smartLists.filterNot { sl -> sl.id == smartListId }) }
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

    private fun serializeRulesJson(rules: List<WebClipRule>): String {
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

    private fun parseRulesJson(raw: String): List<WebClipRule> = runCatching {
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

    private fun serializeListsJson(lists: List<BookmarkList>): String {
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

    private fun parseListsJson(raw: String): List<BookmarkList> = runCatching {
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

    private fun serializeSmartListsJson(smartLists: List<SmartBookmarkList>): String {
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

    private fun parseSmartListsJson(raw: String): List<SmartBookmarkList> = runCatching {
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
