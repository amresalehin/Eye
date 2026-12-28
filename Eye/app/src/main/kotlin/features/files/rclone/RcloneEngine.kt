package com.amresalehin.emregallery.files.rclone

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * High-level Kotlin API over the bundled in-process Rclone RC/RPC runtime.
 *
 * Thin façade preserving 100% API compatibility while delegating RPC utilities,
 * directory/preview caching, OAuth flows, remote configuration, file/transfer operations,
 * and config/backup persistence to dedicated modules.
 */
object RcloneEngine {

    /**
     * Config keys that Rclone stores in obscured form; leaving them blank during edit
     * preserves the existing obscured secret instead of double-obscuring or wiping it.
     */
    val OBSCURED_PASSWORD_KEYS: Set<String> = RcloneRpcUtils.OBSCURED_PASSWORD_KEYS

    data class CachedDirectorySnapshot(
        val entries: List<RcloneEntry>,
        val isFresh: Boolean
    )

    data class RcloneBackupPayload(
        val configText: String,
        val savedTasks: List<RcloneSavedTask>?,
        val isZipBackup: Boolean
    )

    data class RcloneImportSummary(
        val remoteNames: List<String>,
        val importedTaskCount: Int,
        val merged: Boolean,
        val wasZipBackup: Boolean
    )

    // -------------------------------------------------------------------------
    // Availability & Shared RPC Utilities
    // -------------------------------------------------------------------------

    @JvmOverloads
    fun isAvailable(context: Context? = null): Boolean = RcloneNativeBridge.isAvailable(context)

    fun isValidRemoteName(name: String): Boolean = RcloneRpcUtils.isValidRemoteName(name)

    fun normalizeRemoteFs(remoteName: String): String = RcloneRpcUtils.normalizeRemoteFs(remoteName)

    fun normalizeSubPath(path: String): String = RcloneRpcUtils.normalizeSubPath(path)

    fun extractErrorMessage(result: RcloneRpcResult): String = RcloneRpcUtils.extractErrorMessage(result)

    suspend fun getVersion(context: Context): RcloneVersionInfo? = RcloneRpcUtils.getVersion(context)

    internal fun parseVersionInfo(json: String): RcloneVersionInfo? = RcloneRpcUtils.parseVersionInfo(json)

    suspend fun runRawRpc(
        context: Context,
        method: String,
        jsonInput: String
    ): RcloneRpcResult = RcloneRpcUtils.runRawRpc(context, method, jsonInput)

    // -------------------------------------------------------------------------
    // Directory & Preview Caching
    // -------------------------------------------------------------------------

    @JvmOverloads
    fun getCachedEntries(
        remoteName: String,
        remotePath: String = "",
        context: Context? = null
    ): CachedDirectorySnapshot? = RcloneDirectoryCache.getCachedEntries(remoteName, remotePath, context)

    @JvmOverloads
    fun invalidateDirectoryCache(
        remoteName: String? = null,
        remotePath: String? = null,
        context: Context? = null
    ) = RcloneDirectoryCache.invalidateDirectoryCache(remoteName, remotePath, context)

    internal fun clearDirectoryCacheForTests(context: Context? = null) =
        RcloneDirectoryCache.clearDirectoryCacheForTests(context)

    fun isPreviewCachePath(context: Context, path: String): Boolean =
        RclonePreviewCache.isPreviewCachePath(context, path)

    suspend fun openRemoteFileToPreviewCache(
        context: Context,
        remoteName: String,
        entry: RcloneEntry,
        onProgress: ((downloadedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): Result<File> = RclonePreviewCache.openRemoteFileToPreviewCache(context, remoteName, entry, onProgress)

    suspend fun prewarmRemotes(
        context: Context,
        remotes: List<RcloneRemote>,
        maxRemotes: Int = 3
    ) = RcloneDirectoryCache.prewarmRemotes(context, remotes, maxRemotes)

    suspend fun prefetchSubdirectories(
        context: Context,
        remoteName: String,
        entries: List<RcloneEntry>,
        maxDirs: Int = 6,
        concurrency: Int = 3
    ) = RcloneDirectoryCache.prefetchSubdirectories(context, remoteName, entries, maxDirs, concurrency)

    // -------------------------------------------------------------------------
    // OAuth Credentials & Browser Authorization
    // -------------------------------------------------------------------------

    fun saveOAuthClientCredentials(
        context: Context,
        providerType: String,
        clientId: String,
        clientSecret: String
    ) = RcloneOAuthManager.saveOAuthClientCredentials(context, providerType, clientId, clientSecret)

    fun loadOAuthClientCredentials(context: Context, providerType: String): Pair<String, String> =
        RcloneOAuthManager.loadOAuthClientCredentials(context, providerType)

    fun clearOAuthClientCredentials(context: Context, providerType: String) =
        RcloneOAuthManager.clearOAuthClientCredentials(context, providerType)

    suspend fun getOAuthStatus(context: Context): RcloneOAuthStatus? =
        RcloneOAuthManager.getOAuthStatus(context)

    internal fun parseOAuthStatus(json: String): RcloneOAuthStatus? =
        RcloneOAuthManager.parseOAuthStatus(json)

    suspend fun stopOAuthServer(context: Context): Result<Unit> =
        RcloneOAuthManager.stopOAuthServer(context)

    fun isOAuthLoopbackCallbackUrl(url: String, expectedAuthUrl: String? = null): Boolean =
        RcloneOAuthManager.isOAuthLoopbackCallbackUrl(url, expectedAuthUrl)

    fun extractOAuthCallbackError(url: String, expectedAuthUrl: String? = null): String? =
        RcloneOAuthManager.extractOAuthCallbackError(url, expectedAuthUrl)

    suspend fun getRemoteToken(context: Context, name: String): String? =
        RcloneOAuthManager.getRemoteToken(context, name)

    suspend fun hasRemoteToken(context: Context, name: String): Boolean =
        RcloneOAuthManager.hasRemoteToken(context, name)

    suspend fun authorizeOAuthInBrowser(
        context: Context,
        name: String,
        state: String,
        onOpenAuthUrl: (String) -> Unit,
        hasCallbackCompleted: () -> Boolean = { false },
        previousToken: String? = null,
        pollIntervalMs: Long = 150L,
        timeoutMs: Long = 180_000L,
        postCallbackGraceMs: Long = 1_500L
    ): Result<RcloneConfigStep> = RcloneOAuthManager.authorizeOAuthInBrowser(
        context = context,
        name = name,
        state = state,
        onOpenAuthUrl = onOpenAuthUrl,
        hasCallbackCompleted = hasCallbackCompleted,
        previousToken = previousToken,
        pollIntervalMs = pollIntervalMs,
        timeoutMs = timeoutMs,
        postCallbackGraceMs = postCallbackGraceMs
    )

    // -------------------------------------------------------------------------
    // Remote Configuration & Interactive State Machine
    // -------------------------------------------------------------------------

    suspend fun listRemotes(context: Context): Result<List<RcloneRemote>> =
        RcloneRemoteConfigManager.listRemotes(context)

    internal fun parseRemotes(listJson: String, dumpJson: String): List<RcloneRemote> =
        RcloneRemoteConfigManager.parseRemotes(listJson, dumpJson)

    suspend fun createRemote(
        context: Context,
        name: String,
        type: String,
        parameters: Map<String, String>
    ): Result<Unit> = RcloneRemoteConfigManager.createRemote(context, name, type, parameters)

    suspend fun startInteractiveCreate(
        context: Context,
        name: String,
        type: String,
        parameters: Map<String, String> = emptyMap()
    ): Result<RcloneConfigStep> =
        RcloneRemoteConfigManager.startInteractiveCreate(context, name, type, parameters)

    suspend fun continueInteractiveConfig(
        context: Context,
        name: String,
        state: String,
        resultValue: String
    ): Result<RcloneConfigStep> =
        RcloneRemoteConfigManager.continueInteractiveConfig(context, name, state, resultValue)

    internal fun parseConfigStep(json: String): RcloneConfigStep =
        RcloneRemoteConfigManager.parseConfigStep(json)

    suspend fun getRemoteConfig(context: Context, name: String): Result<Map<String, String>> =
        RcloneRemoteConfigManager.getRemoteConfig(context, name)

    suspend fun updateRemote(
        context: Context,
        name: String,
        parameters: Map<String, String>
    ): Result<Unit> = RcloneRemoteConfigManager.updateRemote(context, name, parameters)

    suspend fun startInteractiveUpdate(
        context: Context,
        name: String,
        parameters: Map<String, String> = emptyMap()
    ): Result<RcloneConfigStep> =
        RcloneRemoteConfigManager.startInteractiveUpdate(context, name, parameters)

    suspend fun deleteRemote(context: Context, name: String): Result<Unit> =
        RcloneRemoteConfigManager.deleteRemote(context, name)

    // -------------------------------------------------------------------------
    // File Operations, Transfers, Serve & Jobs
    // -------------------------------------------------------------------------

    suspend fun listEntries(
        context: Context,
        remoteName: String,
        remotePath: String = "",
        forceRefresh: Boolean = false,
        includeModTime: Boolean = false
    ): Result<List<RcloneEntry>> =
        RcloneOperationsClient.listEntries(context, remoteName, remotePath, forceRefresh, includeModTime)

    internal fun parseEntries(json: String): List<RcloneEntry> =
        RcloneOperationsClient.parseEntries(json)

    internal fun parseEntries(bytes: ByteArray): List<RcloneEntry> =
        RcloneOperationsClient.parseEntries(bytes)

    suspend fun about(context: Context, remoteName: String): Result<RcloneAbout> =
        RcloneOperationsClient.about(context, remoteName)

    internal fun parseAbout(json: String): RcloneAbout =
        RcloneOperationsClient.parseAbout(json)

    suspend fun mkdir(context: Context, remoteName: String, remotePath: String): Result<Unit> =
        RcloneOperationsClient.mkdir(context, remoteName, remotePath)

    suspend fun deleteFile(context: Context, remoteName: String, remotePath: String): Result<Unit> =
        RcloneOperationsClient.deleteFile(context, remoteName, remotePath)

    suspend fun purgeDir(context: Context, remoteName: String, remotePath: String): Result<Unit> =
        RcloneOperationsClient.purgeDir(context, remoteName, remotePath)

    suspend fun moveFile(
        context: Context,
        srcFs: String,
        srcRemote: String,
        dstFs: String,
        dstRemote: String
    ): Result<Unit> = RcloneOperationsClient.moveFile(context, srcFs, srcRemote, dstFs, dstRemote)

    suspend fun publicLink(
        context: Context,
        remoteName: String,
        remotePath: String
    ): Result<String> = RcloneOperationsClient.publicLink(context, remoteName, remotePath)

    suspend fun copyFile(
        context: Context,
        srcFs: String,
        srcRemote: String,
        dstFs: String,
        dstRemote: String,
        async: Boolean = false,
        group: String? = null
    ): Result<Long?> = RcloneOperationsClient.copyFile(context, srcFs, srcRemote, dstFs, dstRemote, async, group)

    suspend fun sync(
        context: Context,
        srcFs: String,
        dstFs: String,
        async: Boolean = true,
        group: String? = null
    ): Result<Long?> = RcloneOperationsClient.sync(context, srcFs, dstFs, async, group)

    suspend fun copy(
        context: Context,
        srcFs: String,
        dstFs: String,
        async: Boolean = true,
        group: String? = null
    ): Result<Long?> = RcloneOperationsClient.copy(context, srcFs, dstFs, async, group)

    suspend fun move(
        context: Context,
        srcFs: String,
        dstFs: String,
        async: Boolean = true,
        group: String? = null
    ): Result<Long?> = RcloneOperationsClient.move(context, srcFs, dstFs, async, group)

    suspend fun bisync(
        context: Context,
        path1: String,
        path2: String,
        resync: Boolean = false,
        async: Boolean = true,
        group: String? = null
    ): Result<Long?> = RcloneOperationsClient.bisync(context, path1, path2, resync, async, group)

    suspend fun serveStart(
        context: Context,
        remoteName: String,
        type: String = "http",
        addr: String = "127.0.0.1:0",
        vfsCacheMode: String = "minimal"
    ): Result<RcloneServeInstance> =
        RcloneOperationsClient.serveStart(context, remoteName, type, addr, vfsCacheMode)

    suspend fun serveStop(context: Context, serverId: String): Result<Unit> =
        RcloneOperationsClient.serveStop(context, serverId)

    suspend fun serveList(context: Context): Result<List<RcloneServeInstance>> =
        RcloneOperationsClient.serveList(context)

    suspend fun getJobStatus(context: Context, jobId: Long): Result<RcloneJobStatus> =
        RcloneOperationsClient.getJobStatus(context, jobId)

    internal fun parseJobStatus(jobId: Long, json: String): RcloneJobStatus =
        RcloneOperationsClient.parseJobStatus(jobId, json)

    suspend fun stopJob(context: Context, jobId: Long): Result<Unit> =
        RcloneOperationsClient.stopJob(context, jobId)

    suspend fun getStats(context: Context, group: String? = null): Result<RcloneTransferStats> =
        RcloneOperationsClient.getStats(context, group)

    internal fun parseTransferStats(json: String): RcloneTransferStats =
        RcloneOperationsClient.parseTransferStats(json)

    // -------------------------------------------------------------------------
    // Saved Tasks, Config Files & Backup Import/Export
    // -------------------------------------------------------------------------

    fun loadSavedTasks(context: Context): List<RcloneSavedTask> =
        RcloneConfigBackupStore.loadSavedTasks(context)

    fun saveTasks(context: Context, tasks: List<RcloneSavedTask>) =
        RcloneConfigBackupStore.saveTasks(context, tasks)

    internal fun serializeSavedTasks(tasks: List<RcloneSavedTask>): String =
        RcloneConfigBackupStore.serializeSavedTasks(tasks)

    internal fun parseSavedTasks(json: String): List<RcloneSavedTask> =
        RcloneConfigBackupStore.parseSavedTasks(json)

    suspend fun readConfigText(context: Context): String =
        RcloneConfigBackupStore.readConfigText(context)

    suspend fun reloadConfig(context: Context) =
        RcloneConfigBackupStore.reloadConfig(context)

    suspend fun writeConfigText(context: Context, content: String): Result<File> =
        RcloneConfigBackupStore.writeConfigText(context, content)

    fun parseConfigSectionNames(configText: String): List<String> =
        RcloneConfigBackupStore.parseConfigSectionNames(configText)

    fun mergeRcloneConfigs(existing: String, incoming: String): String =
        RcloneConfigBackupStore.mergeRcloneConfigs(existing, incoming)

    fun parseImportedBytes(bytes: ByteArray): Result<RcloneBackupPayload> =
        RcloneConfigBackupStore.parseImportedBytes(bytes)

    fun buildBackupZipBytes(configText: String, savedTasks: List<RcloneSavedTask>): ByteArray =
        RcloneConfigBackupStore.buildBackupZipBytes(configText, savedTasks)

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        merge: Boolean
    ): Result<RcloneImportSummary> = RcloneConfigBackupStore.importFromUri(context, uri, merge)

    suspend fun exportConfigToUri(context: Context, uri: Uri): Result<Unit> =
        RcloneConfigBackupStore.exportConfigToUri(context, uri)

    suspend fun exportBackupZipToUri(context: Context, uri: Uri): Result<Unit> =
        RcloneConfigBackupStore.exportBackupZipToUri(context, uri)
}
