package com.amresalehin.emre.files.telegram

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class TelegramCloudClipboardPayload(
    val isCut: Boolean,
    val files: List<TelegramDriveItem.File>
)

object TelegramCloudClipboard {
    private val _payload = MutableStateFlow<TelegramCloudClipboardPayload?>(null)
    val payload: StateFlow<TelegramCloudClipboardPayload?> = _payload.asStateFlow()

    fun set(files: List<TelegramDriveItem.File>, isCut: Boolean) {
        _payload.value = if (files.isEmpty()) null else TelegramCloudClipboardPayload(isCut, files)
    }

    fun clear() {
        _payload.value = null
    }
}

/**
 * Lightweight, thread-safe per-account dependency container for Emre Telegram Drive.
 * Each account slot owns an isolated TDLib client, SQLite catalog, and encrypted store,
 * with "default" mapped directly to the legacy paths for seamless single-to-multi-account upgrade.
 */
class TelegramDriveGraph private constructor(
    context: Context,
    val accountId: String
) {
    private val appContext = context.applicationContext

    val gateway: TelegramGateway = TdlibTelegramGateway()
    val secureStore: TelegramSecureStore = TelegramSecureStore(
        context = appContext,
        prefsName = TelegramSecureStore.prefsNameForAccount(accountId)
    )
    private val sharedApiStore: TelegramSecureStore =
        if (accountId == TelegramAccountProfile.DEFAULT_ACCOUNT_ID) {
            secureStore
        } else {
            TelegramSecureStore(appContext)
        }
    val masterPassword: TelegramMasterPassword = TelegramMasterPassword(secureStore)
    val sessionVault: TelegramSessionVault = TelegramSessionVault()
    val database: TelegramDriveDatabase = TelegramDriveDatabase(
        context = appContext,
        dbName = TelegramDriveDatabase.dbNameForAccount(accountId)
    )
    val streamServer: TelegramStreamServer = TelegramStreamServer(gateway)
    val transferRepository: TelegramTransferRepository = TelegramTransferRepository(
        context = appContext,
        gateway = gateway,
        secureStore = secureStore,
        database = database
    )
    val driveRepository: TelegramDriveRepository = TelegramDriveRepository(
        context = appContext,
        gateway = gateway,
        secureStore = secureStore,
        masterPassword = masterPassword,
        sessionVault = sessionVault,
        database = database,
        transferRepository = transferRepository,
        streamServer = streamServer,
        accountId = accountId,
        sharedApiStore = sharedApiStore
    )

    internal fun shutdown() {
        runCatching { driveRepository.clearPendingThumbnails() }
        runCatching { streamServer.stop() }
        runCatching { gateway.close() }
        runCatching { database.close() }
    }

    companion object {
        private const val REGISTRY_PREFS = "emre_telegram_accounts_registry_v1"
        private const val KEY_ACCOUNTS_JSON = "accounts_json"
        private const val KEY_ACTIVE_ACCOUNT_ID = "active_account_id"

        private val lock = Any()
        private val graphs = LinkedHashMap<String, TelegramDriveGraph>()
        @Volatile
        private var registryInitialized = false
        private val _accounts = MutableStateFlow<List<TelegramAccountProfile>>(emptyList())
        private val _activeAccountId = MutableStateFlow(TelegramAccountProfile.DEFAULT_ACCOUNT_ID)
        private val _graphEpoch = MutableStateFlow(0L)
        @Volatile
        private var previousAccountId: String? = null

        private fun ensureRegistryLoaded(context: Context) {
            if (registryInitialized) return
            synchronized(lock) {
                if (registryInitialized) return
                val appCtx = context.applicationContext
                val prefs = appCtx.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
                val parsed = decodeAccounts(prefs.getString(KEY_ACCOUNTS_JSON, null))
                val initialList = if (parsed.isNotEmpty()) {
                    parsed
                } else {
                    val legacyStore = TelegramSecureStore(appCtx)
                    val legacyAuthorized = legacyStore.getBoolean("tg_was_authorized", false)
                    val legacyUserId = legacyStore.getLong("tg_saved_messages_chat_id", 0L)
                    listOf(
                        TelegramAccountProfile(
                            id = TelegramAccountProfile.DEFAULT_ACCOUNT_ID,
                            userId = legacyUserId,
                            displayName = "",
                            isAuthorized = legacyAuthorized
                        )
                    )
                }
                val savedActive = prefs.getString(KEY_ACTIVE_ACCOUNT_ID, null)
                val resolvedActive = if (savedActive != null && initialList.any { it.id == savedActive }) {
                    savedActive
                } else {
                    initialList.first().id
                }
                _accounts.value = initialList
                _activeAccountId.value = resolvedActive
                persistRegistryLocked(appCtx, initialList, resolvedActive)
                registryInitialized = true
            }
        }

        private fun persistRegistryLocked(
            appCtx: Context,
            list: List<TelegramAccountProfile>,
            activeId: String
        ) {
            val prefs = appCtx.getSharedPreferences(REGISTRY_PREFS, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_ACCOUNTS_JSON, encodeAccounts(list))
                .putString(KEY_ACTIVE_ACCOUNT_ID, activeId)
                .apply()
        }

        fun accountsFlow(context: Context): StateFlow<List<TelegramAccountProfile>> {
            ensureRegistryLoaded(context)
            return _accounts.asStateFlow()
        }

        fun activeAccountIdFlow(context: Context): StateFlow<String> {
            ensureRegistryLoaded(context)
            return _activeAccountId.asStateFlow()
        }

        fun graphEpochFlow(context: Context): StateFlow<Long> {
            ensureRegistryLoaded(context)
            return _graphEpoch.asStateFlow()
        }

        fun getActiveAccountId(context: Context): String {
            ensureRegistryLoaded(context)
            return _activeAccountId.value
        }

        fun get(context: Context): TelegramDriveGraph {
            ensureRegistryLoaded(context)
            return getForAccount(context, _activeAccountId.value)
        }

        fun getForAccount(context: Context, accountId: String): TelegramDriveGraph {
            ensureRegistryLoaded(context)
            val resolvedId = accountId.ifBlank { TelegramAccountProfile.DEFAULT_ACCOUNT_ID }
            return synchronized(lock) {
                graphs[resolvedId] ?: TelegramDriveGraph(context.applicationContext, resolvedId).also {
                    graphs[resolvedId] = it
                }
            }
        }

        fun switchAccount(context: Context, accountId: String) {
            ensureRegistryLoaded(context)
            val appCtx = context.applicationContext
            synchronized(lock) {
                val list = _accounts.value
                if (list.none { it.id == accountId }) return
                if (_activeAccountId.value != accountId) {
                    previousAccountId = _activeAccountId.value
                    _activeAccountId.value = accountId
                    persistRegistryLocked(appCtx, list, accountId)
                }
            }
        }

        fun startAddAccount(context: Context): String {
            ensureRegistryLoaded(context)
            val appCtx = context.applicationContext
            return synchronized(lock) {
                val existingPending = _accounts.value.firstOrNull { !it.isAuthorized && it.userId == 0L }
                if (existingPending != null) {
                    if (_activeAccountId.value != existingPending.id) {
                        previousAccountId = _activeAccountId.value
                        _activeAccountId.value = existingPending.id
                        persistRegistryLocked(appCtx, _accounts.value, existingPending.id)
                    }
                    return@synchronized existingPending.id
                }
                val newId = "acc_${System.currentTimeMillis()}"
                val newProfile = TelegramAccountProfile(
                    id = newId,
                    isAuthorized = false,
                    addedAt = System.currentTimeMillis()
                )
                val updated = _accounts.value + newProfile
                previousAccountId = _activeAccountId.value
                _accounts.value = updated
                _activeAccountId.value = newId
                persistRegistryLocked(appCtx, updated, newId)
                newId
            }
        }

        fun cancelAddAccount(context: Context, accountId: String) {
            ensureRegistryLoaded(context)
            val appCtx = context.applicationContext
            synchronized(lock) {
                val currentList = _accounts.value
                if (currentList.size <= 1) return
                val target = currentList.firstOrNull { it.id == accountId } ?: return
                if (target.isAuthorized) return
                val removedGraph = graphs.remove(accountId)
                removedGraph?.shutdown()
                deleteAccountArtifacts(appCtx, accountId)
                val remaining = currentList.filterNot { it.id == accountId }
                val fallbackId = previousAccountId?.takeIf { prev -> remaining.any { it.id == prev } }
                    ?: remaining.firstOrNull { it.isAuthorized }?.id
                    ?: remaining.first().id
                previousAccountId = null
                _accounts.value = remaining
                _activeAccountId.value = fallbackId
                persistRegistryLocked(appCtx, remaining, fallbackId)
            }
        }

        fun updateAccountProfile(
            context: Context,
            accountId: String,
            userId: Long,
            displayName: String,
            username: String?,
            phoneNumber: String?,
            isAuthorized: Boolean,
            profilePhotoPath: String? = null
        ) {
            ensureRegistryLoaded(context)
            val appCtx = context.applicationContext
            synchronized(lock) {
                val currentList = _accounts.value
                val duplicate = if (userId != 0L && isAuthorized) {
                    currentList.firstOrNull { it.id != accountId && it.userId == userId }
                } else {
                    null
                }
                if (duplicate != null) {
                    // User signed into an account already tracked under another slot: switch to the existing slot
                    // and remove the newly created duplicate slot cleanly.
                    val merged = currentList.mapNotNull { item ->
                        when (item.id) {
                            accountId -> null
                            duplicate.id -> item.copy(
                                userId = userId,
                                displayName = displayName.ifBlank { item.displayName },
                                username = username ?: item.username,
                                phoneNumber = phoneNumber ?: item.phoneNumber,
                                profilePhotoPath = profilePhotoPath?.takeIf { it.isNotBlank() } ?: item.profilePhotoPath,
                                isAuthorized = true
                            )
                            else -> item
                        }
                    }
                    graphs.remove(accountId)?.shutdown()
                    deleteAccountArtifacts(appCtx, accountId)
                    _accounts.value = merged
                    _activeAccountId.value = duplicate.id
                    persistRegistryLocked(appCtx, merged, duplicate.id)
                    return
                }
                val updated = currentList.map { item ->
                    if (item.id == accountId) {
                        item.copy(
                            userId = if (userId != 0L) userId else item.userId,
                            displayName = displayName.ifBlank { item.displayName },
                            username = username ?: item.username,
                            phoneNumber = phoneNumber ?: item.phoneNumber,
                            profilePhotoPath = profilePhotoPath?.takeIf { it.isNotBlank() } ?: item.profilePhotoPath,
                            isAuthorized = isAuthorized
                        )
                    } else {
                        item
                    }
                }
                if (updated != currentList) {
                    _accounts.value = updated
                    persistRegistryLocked(appCtx, updated, _activeAccountId.value)
                }
            }
        }

        fun markAccountAuthorizedState(context: Context, accountId: String, isAuthorized: Boolean) {
            ensureRegistryLoaded(context)
            val appCtx = context.applicationContext
            synchronized(lock) {
                val currentList = _accounts.value
                val updated = currentList.map { item ->
                    if (item.id == accountId && item.isAuthorized != isAuthorized) {
                        item.copy(isAuthorized = isAuthorized)
                    } else {
                        item
                    }
                }
                if (updated != currentList) {
                    _accounts.value = updated
                    persistRegistryLocked(appCtx, updated, _activeAccountId.value)
                }
            }
        }

        fun removeAccount(context: Context, accountId: String) {
            ensureRegistryLoaded(context)
            val appCtx = context.applicationContext
            synchronized(lock) {
                val removedGraph = graphs.remove(accountId)
                removedGraph?.shutdown()
                val currentList = _accounts.value
                if (currentList.size > 1) {
                    deleteAccountArtifacts(appCtx, accountId)
                    val remaining = currentList.filterNot { it.id == accountId }
                    val nextActive = if (_activeAccountId.value == accountId) {
                        remaining.firstOrNull { it.isAuthorized }?.id ?: remaining.first().id
                    } else {
                        _activeAccountId.value
                    }
                    _accounts.value = remaining
                    _activeAccountId.value = nextActive
                    persistRegistryLocked(appCtx, remaining, nextActive)
                } else {
                    // Last remaining account: preserve API credentials on default store, wipe session & DB,
                    // and reset profile to unauthorized so the login screen starts fresh.
                    val apiId = removedGraph?.secureStore?.getApiId() ?: 0
                    val apiHash = removedGraph?.secureStore?.getApiHash().orEmpty()
                    deleteAccountArtifacts(appCtx, accountId)
                    val resetStore = TelegramSecureStore(appCtx, TelegramSecureStore.prefsNameForAccount(accountId))
                    if (apiId > 0 && apiHash.isNotBlank()) {
                        resetStore.saveApiCredentials(apiId, apiHash)
                    }
                    val resetProfile = TelegramAccountProfile(
                        id = accountId,
                        userId = 0L,
                        displayName = "",
                        username = null,
                        phoneNumber = null,
                        isAuthorized = false
                    )
                    val updated = listOf(resetProfile)
                    _accounts.value = updated
                    _activeAccountId.value = accountId
                    persistRegistryLocked(appCtx, updated, accountId)
                    _graphEpoch.value = _graphEpoch.value + 1L
                }
            }
        }

        private fun deleteAccountArtifacts(appCtx: Context, accountId: String) {
            runCatching { TelegramDriveFileUtils.deleteAccountStorage(appCtx, accountId) }
            runCatching { appCtx.deleteDatabase(TelegramDriveDatabase.dbNameForAccount(accountId)) }
            runCatching {
                TelegramSecureStore(appCtx, TelegramSecureStore.prefsNameForAccount(accountId)).clearAll()
            }
        }

        private fun encodeAccounts(list: List<TelegramAccountProfile>): String {
            val arr = JSONArray()
            list.forEach { acc ->
                arr.put(
                    JSONObject().apply {
                        put("id", acc.id)
                        put("userId", acc.userId)
                        put("displayName", acc.displayName)
                        if (!acc.username.isNullOrBlank()) put("username", acc.username)
                        if (!acc.phoneNumber.isNullOrBlank()) put("phoneNumber", acc.phoneNumber)
                        if (!acc.profilePhotoPath.isNullOrBlank()) put("profilePhotoPath", acc.profilePhotoPath)
                        put("isAuthorized", acc.isAuthorized)
                        put("addedAt", acc.addedAt)
                    }
                )
            }
            return arr.toString()
        }

        private fun decodeAccounts(raw: String?): List<TelegramAccountProfile> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "").ifBlank { continue }
                        add(
                            TelegramAccountProfile(
                                id = id,
                                userId = obj.optLong("userId", 0L),
                                displayName = obj.optString("displayName", ""),
                                username = obj.optString("username", "").takeIf { it.isNotBlank() },
                                phoneNumber = obj.optString("phoneNumber", "").takeIf { it.isNotBlank() },
                                profilePhotoPath = obj.optString("profilePhotoPath", "").takeIf { it.isNotBlank() },
                                isAuthorized = obj.optBoolean("isAuthorized", false),
                                addedAt = obj.optLong("addedAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
