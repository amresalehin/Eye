package com.amresalehin.emregallery.ai

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.amresalehin.emregallery.data.LockedVaultManager
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.isLocalEndpoint
import kotlinx.coroutines.flow.first
import java.io.File

sealed class AiPrivacyDecision {
    data object Allowed : AiPrivacyDecision()

    data class Blocked(
        val reason: String,
        val code: BlockCode
    ) : AiPrivacyDecision()

    val isAllowed: Boolean get() = this is Allowed
    val blockedReason: String? get() = (this as? Blocked)?.reason
}

enum class BlockCode {
    STRICT_LOCAL_ONLY,
    LOCKED_VAULT,
    HIDDEN_OR_BIN,
    EXCLUDED_FOLDER
}

/**
 * Central privacy guardrail enforced before any image or metadata leaves the device
 * to an external cloud AI endpoint.
 */
object AiPrivacyGuard {

    suspend fun checkCloudUploadAllowed(
        context: Context,
        mediaUri: String,
        config: AiConfig,
        relativePathHint: String? = null
    ): AiPrivacyDecision {
        val appContext = context.applicationContext
        val isLocal = isLocalEndpoint(config.normalizedBaseUrl)
        if (config.strictLocalOnly && !isLocal) {
            return AiPrivacyDecision.Blocked(
                reason = "Strict Local-Only mode is enabled. External cloud AI requests are blocked.",
                code = BlockCode.STRICT_LOCAL_ONLY
            )
        }

        if (isLockedVaultUri(appContext, mediaUri)) {
            return AiPrivacyDecision.Blocked(
                reason = "Locked Folder items are never sent to cloud AI.",
                code = BlockCode.LOCKED_VAULT
            )
        }

        val prefsRepo = PreferencesRepository.getInstance(appContext)
        val hiddenUris = runCatching { prefsRepo.hidden.first() }.getOrDefault(emptySet())
        val binUris = runCatching { prefsRepo.bin.first() }.getOrDefault(emptySet())
        if (mediaUri in hiddenUris || mediaUri in binUris) {
            return AiPrivacyDecision.Blocked(
                reason = "Hidden or binned items are never sent to cloud AI.",
                code = BlockCode.HIDDEN_OR_BIN
            )
        }

        val excludedFolders = AiIndexingSettings.getExcludedFolders(appContext)
        if (excludedFolders.isNotEmpty()) {
            val resolvedFolder = resolveRelativeFolderPath(appContext, mediaUri, relativePathHint)
            if (resolvedFolder != null && AiIndexingSettings.isFolderExcluded(resolvedFolder, excludedFolders)) {
                return AiPrivacyDecision.Blocked(
                    reason = "Folder \"$resolvedFolder\" is excluded from cloud AI in Privacy settings.",
                    code = BlockCode.EXCLUDED_FOLDER
                )
            }
        }

        return AiPrivacyDecision.Allowed
    }

    fun checkTextCloudRequestAllowed(config: AiConfig): AiPrivacyDecision {
        if (config.strictLocalOnly && !isLocalEndpoint(config.normalizedBaseUrl)) {
            return AiPrivacyDecision.Blocked(
                reason = "Strict Local-Only mode is enabled. External cloud AI requests are blocked.",
                code = BlockCode.STRICT_LOCAL_ONLY
            )
        }
        return AiPrivacyDecision.Allowed
    }

    internal fun evaluatePolicy(
        strictLocalOnly: Boolean,
        endpointUrl: String,
        isLockedVault: Boolean,
        isHiddenOrBin: Boolean,
        relativePath: String?,
        excludedFolders: Set<String>
    ): AiPrivacyDecision {
        if (strictLocalOnly && !isLocalEndpoint(endpointUrl)) {
            return AiPrivacyDecision.Blocked(
                reason = "Strict Local-Only mode is enabled. External cloud AI requests are blocked.",
                code = BlockCode.STRICT_LOCAL_ONLY
            )
        }
        if (isLockedVault) {
            return AiPrivacyDecision.Blocked(
                reason = "Locked Folder items are never sent to cloud AI.",
                code = BlockCode.LOCKED_VAULT
            )
        }
        if (isHiddenOrBin) {
            return AiPrivacyDecision.Blocked(
                reason = "Hidden or binned items are never sent to cloud AI.",
                code = BlockCode.HIDDEN_OR_BIN
            )
        }
        if (!relativePath.isNullOrBlank() && AiIndexingSettings.isFolderExcluded(relativePath, excludedFolders)) {
            val normalized = AiIndexingSettings.normalizeFolderPath(relativePath)
            return AiPrivacyDecision.Blocked(
                reason = "Folder \"$normalized\" is excluded from cloud AI in Privacy settings.",
                code = BlockCode.EXCLUDED_FOLDER
            )
        }
        return AiPrivacyDecision.Allowed
    }

    internal fun isLockedVaultUri(context: Context, mediaUri: String): Boolean {
        val vaultDir = File(context.applicationContext.filesDir, "locked_vault")
        val parsed = runCatching { Uri.parse(mediaUri) }.getOrNull()
        val candidatePath = when {
            parsed == null -> mediaUri
            parsed.scheme == "file" || parsed.scheme == null -> parsed.path ?: mediaUri
            else -> null
        }
        if (!candidatePath.isNullOrBlank()) {
            val vaultCanonical = runCatching { vaultDir.canonicalPath }.getOrElse { vaultDir.absolutePath }
            val fileCanonical = runCatching { File(candidatePath).canonicalPath }.getOrElse { File(candidatePath).absolutePath }
            if (fileCanonical == vaultCanonical || fileCanonical.startsWith("$vaultCanonical${File.separator}")) {
                return true
            }
        }
        return runCatching {
            LockedVaultManager(context.applicationContext).getVaultItems().any { it.uri == mediaUri }
        }.getOrDefault(false)
    }

    private fun resolveRelativeFolderPath(
        context: Context,
        mediaUri: String,
        relativePathHint: String?
    ): String? {
        if (!relativePathHint.isNullOrBlank()) {
            return AiIndexingSettings.normalizeFolderPath(relativePathHint)
        }
        val uri = runCatching { Uri.parse(mediaUri) }.getOrNull() ?: return null
        if (uri.scheme == "content") {
            val fromMediaStore = runCatching {
                val projection = buildList {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        add(MediaStore.MediaColumns.RELATIVE_PATH)
                    }
                    add(MediaStore.MediaColumns.DATA)
                }.toTypedArray()
                context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val relIdx = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                        if (relIdx >= 0 && !cursor.isNull(relIdx)) {
                            val rel = cursor.getString(relIdx)
                            if (!rel.isNullOrBlank()) return@use AiIndexingSettings.normalizeFolderPath(rel)
                        }
                    }
                    val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (dataIdx >= 0 && !cursor.isNull(dataIdx)) {
                        val dataPath = cursor.getString(dataIdx)
                        if (!dataPath.isNullOrBlank()) {
                            return@use extractRelativeFolderFromAbsolutePath(dataPath)
                        }
                    }
                    null
                }
            }.getOrNull()
            if (fromMediaStore != null) return fromMediaStore
        }
        if (uri.scheme == "file" || uri.scheme == null) {
            val path = uri.path ?: mediaUri
            return extractRelativeFolderFromAbsolutePath(path)
        }
        return null
    }

    internal fun extractRelativeFolderFromAbsolutePath(absolutePath: String): String? {
        val parent = File(absolutePath).parent ?: return null
        val normalized = parent.replace('\\', '/').trimEnd('/')
        val emulatedPrefix = Regex("^/storage/emulated/\\d+/")
        val stripped = normalized.replace(emulatedPrefix, "")
        return stripped.takeIf { it.isNotBlank() }?.let { AiIndexingSettings.normalizeFolderPath(it) }
    }
}
