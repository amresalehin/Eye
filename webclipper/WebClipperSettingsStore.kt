package com.amresalehin.emregallery.pkm.webclipper

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.amresalehin.emregallery.pkm.vault.KnowledgeVaultManager

internal object WebClipperSettingsStore : WebClipperSettingsContract {

    internal const val PREFS_NAME = "emre_web_clipper_prefs"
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
    internal const val KEY_BOOKMARK_CATEGORY_MIGRATION = "bookmark_category_migration_v1"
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
    override val settingsFlow: StateFlow<WebClipperSettings> = _settingsFlow.asStateFlow()

    private val _readerPrefsFlow = MutableStateFlow(ReaderTypographyPrefs())
    override val readerPrefsFlow: StateFlow<ReaderTypographyPrefs> = _readerPrefsFlow.asStateFlow()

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
                put(KEY_RULES_JSON, JSONArray(WebClipperSettingsJsonCodec.serializeRulesJson(settings.rules)))
                put(KEY_LISTS_JSON, JSONArray(WebClipperSettingsJsonCodec.serializeListsJson(settings.lists)))
                put(KEY_SMART_LISTS_JSON, JSONArray(WebClipperSettingsJsonCodec.serializeSmartListsJson(settings.smartLists)))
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

    override fun getSettings(context: Context): WebClipperSettings {
        if (!settingsInitialized) {
            synchronized(this) {
                if (!settingsInitialized) {
                    val appCtx = context.applicationContext
                    val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    val vaultCfg = readVaultConfigJson(appCtx)

                    val prefsHasState = prefs.contains(KEY_RULES_JSON) || prefs.contains(KEY_LISTS_JSON) || prefs.contains(KEY_SMART_LISTS_JSON)
                    val rulesRaw = prefs.getString(KEY_RULES_JSON, null)
                        ?: vaultCfg?.optJSONArray(KEY_RULES_JSON)?.toString()
                    val rules = if (rulesRaw == null) WebClipperSettings.defaultRules() else WebClipperSettingsJsonCodec.parseRulesJson(rulesRaw)
                    val listsRaw = prefs.getString(KEY_LISTS_JSON, null)
                        ?: vaultCfg?.optJSONArray(KEY_LISTS_JSON)?.toString()
                    val lists = listsRaw?.let(WebClipperSettingsJsonCodec::parseListsJson).orEmpty()
                    val smartRaw = prefs.getString(KEY_SMART_LISTS_JSON, null)
                        ?: vaultCfg?.optJSONArray(KEY_SMART_LISTS_JSON)?.toString()
                    val smartLists = smartRaw?.let(WebClipperSettingsJsonCodec::parseSmartListsJson).orEmpty()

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
                            .putString(KEY_RULES_JSON, WebClipperSettingsJsonCodec.serializeRulesJson(loaded.rules))
                            .putString(KEY_LISTS_JSON, WebClipperSettingsJsonCodec.serializeListsJson(loaded.lists))
                            .putString(KEY_SMART_LISTS_JSON, WebClipperSettingsJsonCodec.serializeSmartListsJson(loaded.smartLists))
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

    override fun updateSettings(context: Context, update: (WebClipperSettings) -> WebClipperSettings): WebClipperSettings {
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
            .putString(KEY_RULES_JSON, WebClipperSettingsJsonCodec.serializeRulesJson(next.rules))
            .putString(KEY_LISTS_JSON, WebClipperSettingsJsonCodec.serializeListsJson(next.lists))
            .putString(KEY_SMART_LISTS_JSON, WebClipperSettingsJsonCodec.serializeSmartListsJson(next.smartLists))
            .apply()
        _settingsFlow.value = next
        settingsInitialized = true
        writeVaultConfig(appCtx, next, getReaderTypographyPrefs(appCtx))
        return next
    }

    override fun getReaderTypographyPrefs(context: Context): ReaderTypographyPrefs {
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

    override fun updateReaderTypographyPrefs(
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
}
