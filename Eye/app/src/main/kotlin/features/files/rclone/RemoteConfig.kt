package com.amresalehin.emregallery.files.rclone

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject

/**
 * Remote CRUD (`config/listremotes`, `config/create`, `config/get`, `config/update`,
 * `config/delete`) and Rclone interactive configuration state machine.
 */
internal object RcloneRemoteConfigManager {

    suspend fun listRemotes(context: Context): Result<List<RcloneRemote>> = coroutineScope {
        suspend fun fetchOnce(): Result<List<RcloneRemote>> = coroutineScope {
            val listDeferred = async { RcloneNativeBridge.rpc(context, "config/listremotes", "{}") }
            val dumpDeferred = async { RcloneNativeBridge.rpc(context, "config/dump", "{}") }
            val listRes = listDeferred.await()
            if (!listRes.isSuccess) {
                return@coroutineScope Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(listRes)))
            }
            val dumpRes = dumpDeferred.await()
            val dumpJson = if (dumpRes.isSuccess) dumpRes.output else "{}"
            Result.success(parseRemotes(listRes.output, dumpJson))
        }

        val initial = fetchOnce()
        val remotes = initial.getOrNull()
        if (remotes != null && remotes.isEmpty()) {
            val diskSections = RcloneConfigBackupStore.parseConfigSectionNames(RcloneConfigBackupStore.readConfigText(context))
            if (diskSections.isNotEmpty()) {
                RcloneConfigBackupStore.reloadConfig(context)
                return@coroutineScope fetchOnce()
            }
        }
        initial
    }

    internal fun parseRemotes(listJson: String, dumpJson: String): List<RcloneRemote> {
        val listObj = runCatching { JSONObject(listJson) }.getOrNull() ?: return emptyList()
        val dumpObj = runCatching { JSONObject(dumpJson) }.getOrNull()
        val remotesArray: JSONArray = listObj.optJSONArray("remotes") ?: return emptyList()
        val out = ArrayList<RcloneRemote>(remotesArray.length())
        for (i in 0 until remotesArray.length()) {
            val name = remotesArray.optString(i).trim()
            if (name.isEmpty()) continue
            val type = dumpObj?.optJSONObject(name)?.optString("type").orEmpty().ifBlank { "remote" }
            out.add(RcloneRemote(name = name, type = type))
        }
        return out.sortedBy { it.name.lowercase() }
    }

    suspend fun createRemote(
        context: Context,
        name: String,
        type: String,
        parameters: Map<String, String>
    ): Result<Unit> {
        val cleanName = name.trim()
        if (!RcloneRpcUtils.isValidRemoteName(cleanName)) {
            return Result.failure(IllegalArgumentException("Remote name must use letters, digits, _, ., or -"))
        }
        val cleanType = type.trim()
        if (cleanType.isEmpty()) {
            return Result.failure(IllegalArgumentException("Remote type cannot be empty"))
        }
        val paramsJson = JSONObject()
        parameters.forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty() && v.isNotBlank()) {
                paramsJson.put(key, v.trim())
            }
        }
        val payload = JSONObject().apply {
            put("name", cleanName)
            put("type", cleanType)
            put("parameters", paramsJson)
            put("opt", JSONObject().put("obscure", true).put("nonInteractive", true))
        }
        val res = RcloneNativeBridge.rpc(context, "config/create", payload.toString())
        return if (res.isSuccess) {
            RcloneConfigBackupStore.reloadConfig(context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
    }

    /**
     * Starts Rclone's non-interactive config state machine (`config/create` with `nonInteractive=true`),
     * used for OAuth providers (Google Drive, OneDrive, Dropbox, Google Photos, Box, pCloud, Yandex).
     */
    suspend fun startInteractiveCreate(
        context: Context,
        name: String,
        type: String,
        parameters: Map<String, String> = emptyMap()
    ): Result<RcloneConfigStep> {
        val cleanName = name.trim()
        if (!RcloneRpcUtils.isValidRemoteName(cleanName)) {
            return Result.failure(IllegalArgumentException("Remote name must use letters, digits, _, ., or -"))
        }
        val cleanType = type.trim()
        if (cleanType.isEmpty()) {
            return Result.failure(IllegalArgumentException("Remote type cannot be empty"))
        }
        val paramsJson = JSONObject()
        parameters.forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty() && v.isNotBlank()) {
                paramsJson.put(key, v.trim())
            }
        }
        val payload = JSONObject().apply {
            put("name", cleanName)
            put("type", cleanType)
            put("parameters", paramsJson)
            put("opt", JSONObject().put("obscure", true).put("nonInteractive", true))
        }
        val res = RcloneNativeBridge.rpc(context, "config/create", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
        return Result.success(parseConfigStep(res.output))
    }

    /**
     * Advances Rclone's interactive config state machine (`config/update` with `state` + `result`).
     */
    suspend fun continueInteractiveConfig(
        context: Context,
        name: String,
        state: String,
        resultValue: String
    ): Result<RcloneConfigStep> {
        val payload = JSONObject().apply {
            put("name", name.trim())
            put("parameters", JSONObject())
            put(
                "opt",
                JSONObject()
                    .put("nonInteractive", true)
                    .put("continue", true)
                    .put("state", state)
                    .put("result", resultValue)
            )
        }
        val res = RcloneNativeBridge.rpc(context, "config/update", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
        return Result.success(parseConfigStep(res.output))
    }

    internal fun parseConfigStep(json: String): RcloneConfigStep {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return RcloneConfigStep(state = "")
        val state = obj.optCleanString("State").trim()
        val error = obj.optCleanString("Error").trim()
        val opt = obj.optJSONObject("Option")
        val examples = mutableListOf<RcloneConfigExample>()
        val exArr = opt?.optJSONArray("Examples")
        if (exArr != null) {
            for (i in 0 until exArr.length()) {
                val ex = exArr.optJSONObject(i) ?: continue
                examples.add(
                    RcloneConfigExample(
                        value = ex.optCleanString("Value"),
                        help = ex.optCleanString("Help")
                    )
                )
            }
        }
        val rawDefault = opt?.let {
            if (it.isNull("Default")) "" else it.opt("Default")?.toString().orEmpty()
        }.orEmpty()
        return RcloneConfigStep(
            state = state,
            optionName = opt?.optCleanString("Name").orEmpty(),
            optionHelp = opt?.optCleanString("Help").orEmpty(),
            optionType = opt?.optCleanString("Type").orEmpty().ifBlank { "string" },
            defaultValue = opt?.optCleanString("DefaultStr").orEmpty()
                .ifBlank { rawDefault },
            examples = examples,
            error = error,
            exclusive = opt?.optBoolean("Exclusive", false) ?: false,
            isPassword = opt?.optBoolean("IsPassword", false) ?: false,
            required = opt?.optBoolean("Required", false) ?: false
        )
    }


    suspend fun getRemoteConfig(context: Context, name: String): Result<Map<String, String>> {
        val payload = JSONObject().put("name", name.trim())
        val res = RcloneNativeBridge.rpc(context, "config/get", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
        val obj = runCatching { JSONObject(res.output) }.getOrNull() ?: JSONObject()
        val map = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optCleanString(k)
            if (k != "type" && k != "token") {
                map[k] = v
            }
        }
        return Result.success(map)
    }

    suspend fun updateRemote(
        context: Context,
        name: String,
        parameters: Map<String, String>
    ): Result<Unit> {
        val paramsJson = JSONObject()
        parameters.forEach { (k, v) ->
            val key = k.trim()
            val trimmed = v.trim()
            if (key.isNotEmpty() && !(key in RcloneRpcUtils.OBSCURED_PASSWORD_KEYS && trimmed.isEmpty())) {
                paramsJson.put(key, trimmed)
            }
        }
        val payload = JSONObject().apply {
            put("name", name.trim())
            put("parameters", paramsJson)
            put("opt", JSONObject().put("obscure", true).put("nonInteractive", true))
        }
        val res = RcloneNativeBridge.rpc(context, "config/update", payload.toString())
        return if (res.isSuccess) {
            RcloneConfigBackupStore.reloadConfig(context)
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
    }

    /**
     * Updates an existing remote's parameters and starts Rclone's interactive config/re-auth
     * state machine (`config/update` with `all=true`, `nonInteractive=true`), allowing OAuth
     * remotes to re-authorize after changing `client_id` / `client_secret` or token expiry.
     */
    suspend fun startInteractiveUpdate(
        context: Context,
        name: String,
        parameters: Map<String, String> = emptyMap()
    ): Result<RcloneConfigStep> {
        val cleanName = name.trim()
        if (!RcloneRpcUtils.isValidRemoteName(cleanName)) {
            return Result.failure(IllegalArgumentException("Remote name must use letters, digits, _, ., or -"))
        }
        val paramsJson = JSONObject()
        parameters.forEach { (k, v) ->
            val key = k.trim()
            val trimmed = v.trim()
            if (key.isNotEmpty() && !(key in RcloneRpcUtils.OBSCURED_PASSWORD_KEYS && trimmed.isEmpty())) {
                paramsJson.put(key, trimmed)
            }
        }
        val payload = JSONObject().apply {
            put("name", cleanName)
            put("parameters", paramsJson)
            put(
                "opt",
                JSONObject()
                    .put("obscure", true)
                    .put("nonInteractive", true)
                    .put("all", true)
            )
        }
        val res = RcloneNativeBridge.rpc(context, "config/update", payload.toString())
        if (!res.isSuccess) {
            return Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
        RcloneConfigBackupStore.reloadConfig(context)
        return Result.success(parseConfigStep(res.output))
    }

    suspend fun deleteRemote(context: Context, name: String): Result<Unit> {
        val payload = JSONObject().put("name", name.trim())
        val res = RcloneNativeBridge.rpc(context, "config/delete", payload.toString())
        return if (res.isSuccess) {
            RcloneDirectoryCache.invalidateDirectoryCache(name, context = context)
            runCatching { RcloneNativeBridge.rpc(context, "fscache/clear", "{}") }
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(RcloneRpcUtils.extractErrorMessage(res)))
        }
    }
}
