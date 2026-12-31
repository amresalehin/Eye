package com.amresalehin.emre.files.telegram

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.amresalehin.emre.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import com.amresalehin.emre.ai.documents.PdfOcrExtractor
import com.amresalehin.emre.files.converter.ConversionOptions
import com.amresalehin.emre.files.converter.ConvertFormat
import com.amresalehin.emre.files.converter.ConvertOutputMode
import com.amresalehin.emre.files.converter.FileConverterEngine
import com.amresalehin.emre.files.rclone.RcloneEngine
import com.amresalehin.emre.files.rclone.RcloneEntry
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

// ==================== Authentication ====================

internal fun TelegramDriveRepository.handleAuthState(state: TdApi.AuthorizationState) {
    when (state) {
        is TdApi.AuthorizationStateWaitTdlibParameters -> {
            val creds = resolveActiveApiCredentials()
            if (creds != null) {
                sendTdlibParameters(creds.first, creds.second)
            } else {
                _authStep.value = TelegramAuthStep.NEED_API_CREDENTIALS
            }
        }
        is TdApi.AuthorizationStateWaitPhoneNumber -> {
            secureStore.saveBoolean(TelegramDriveRepository.KEY_WAS_AUTHORIZED, false)
            TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
            _authDetails.update { it.copy(isSubmitting = false, qrLink = "") }
            _authStep.value = TelegramAuthStep.NEED_PHONE_NUMBER
        }
        is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> {
            secureStore.saveBoolean(TelegramDriveRepository.KEY_WAS_AUTHORIZED, false)
            TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
            _authError.value = null
            _authDetails.update { it.copy(qrLink = state.link, isSubmitting = false) }
            _authStep.value = TelegramAuthStep.NEED_QR_CONFIRMATION
        }
        is TdApi.AuthorizationStateWaitEmailAddress -> {
            secureStore.saveBoolean(TelegramDriveRepository.KEY_WAS_AUTHORIZED, false)
            TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
            _authDetails.update { it.copy(isSubmitting = false) }
            _authStep.value = TelegramAuthStep.NEED_EMAIL_ADDRESS
        }
        is TdApi.AuthorizationStateWaitEmailCode -> {
            secureStore.saveBoolean(TelegramDriveRepository.KEY_WAS_AUTHORIZED, false)
            TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
            _authDetails.update {
                it.copy(
                    emailAddressPattern = state.codeInfo.emailAddressPattern,
                    isSubmitting = false
                )
            }
            _authStep.value = TelegramAuthStep.NEED_EMAIL_CODE
        }
        is TdApi.AuthorizationStateWaitCode -> {
            secureStore.saveBoolean(TelegramDriveRepository.KEY_WAS_AUTHORIZED, false)
            TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
            val info = state.codeInfo
            _authDetails.update {
                it.copy(
                    phoneNumber = info.phoneNumber.ifBlank { it.phoneNumber },
                    codeTypeLabel = describeAuthCodeType(info.type),
                    nextCodeTypeLabel = info.nextType?.let { next -> describeAuthCodeType(next) },
                    codeLength = extractAuthCodeLength(info.type),
                    resendTimeoutSeconds = info.timeout.coerceAtLeast(0),
                    isSubmitting = false
                )
            }
            _authStep.value = TelegramAuthStep.NEED_AUTH_CODE
        }
        is TdApi.AuthorizationStateWaitPassword -> {
            secureStore.saveBoolean(TelegramDriveRepository.KEY_WAS_AUTHORIZED, false)
            TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
            _authDetails.update {
                it.copy(
                    passwordHint = state.passwordHint.orEmpty(),
                    hasRecoveryEmail = state.hasRecoveryEmailAddress,
                    recoveryEmailPattern = state.recoveryEmailAddressPattern.orEmpty(),
                    isSubmitting = false
                )
            }
            _authStep.value = TelegramAuthStep.NEED_PASSWORD
        }
        is TdApi.AuthorizationStateWaitRegistration -> {
            secureStore.saveBoolean(TelegramDriveRepository.KEY_WAS_AUTHORIZED, false)
            TelegramDriveGraph.markAccountAuthorizedState(context, accountId, false)
            _authDetails.update { it.copy(isSubmitting = false) }
            _authStep.value = TelegramAuthStep.NEED_REGISTRATION
        }
        is TdApi.AuthorizationStateReady -> {
            secureStore.saveBoolean(TelegramDriveRepository.KEY_WAS_AUTHORIZED, true)
            TelegramDriveGraph.markAccountAuthorizedState(context, accountId, true)
            _authError.value = null
            _authDetails.value = TelegramAuthDetails()
            _authStep.value = TelegramAuthStep.READY
            refreshAccountProfileMetadata()
            applyCacheSettings()
            fetchFiles()
            refreshTelegramChats()
        }
        is TdApi.AuthorizationStateLoggingOut,
        is TdApi.AuthorizationStateClosing,
        is TdApi.AuthorizationStateClosed -> {
            secureStore.saveBoolean(TelegramDriveRepository.KEY_WAS_AUTHORIZED, false)
            _authStep.value = if (hasBuiltInApiCredentials) {
                TelegramAuthStep.NEED_PHONE_NUMBER
            } else {
                TelegramAuthStep.NEED_API_CREDENTIALS
            }
        }
    }
}

internal fun TelegramDriveRepository.sendTdlibParameters(apiId: Int, apiHash: String) {
    val versionName = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
    }.getOrDefault("1.0")
    val params = TdApi.SetTdlibParameters(
        false,
        TelegramDriveFileUtils.scopedTdlibDir(context, accountId).absolutePath,
        TelegramDriveFileUtils.scopedTdlibFilesDir(context, accountId).absolutePath,
        ByteArray(0),
        true,
        true,
        true,
        false,
        apiId,
        apiHash,
        "en",
        Build.MODEL,
        Build.VERSION.RELEASE,
        versionName
    )
    gateway.send(params) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            _authStep.value = if (hasBuiltInApiCredentials) {
                TelegramAuthStep.NEED_PHONE_NUMBER
            } else {
                TelegramAuthStep.NEED_API_CREDENTIALS
            }
        } else {
            _authError.value = null
            applyCacheSettings()
            gateway.send(TdApi.GetAuthorizationState()) { stateObj ->
                if (stateObj is TdApi.AuthorizationState) {
                    handleAuthState(stateObj)
                }
            }
        }
    }
}

fun TelegramDriveRepository.saveApiCredentials(apiId: Int, apiHash: String) {
    if (apiId <= 0 || apiHash.isBlank()) {
        _authError.value = "Enter a valid numeric API ID and non-empty API Hash."
        return
    }
    _authError.value = null
    secureStore.saveApiCredentials(apiId, apiHash.trim())
    if (_authStep.value == TelegramAuthStep.NEED_API_CREDENTIALS ||
        _authStep.value == TelegramAuthStep.INITIALIZING
    ) {
        sendTdlibParameters(apiId, apiHash.trim())
    }
}

internal fun TelegramDriveRepository.describeAuthCodeType(type: TdApi.AuthenticationCodeType): String = when (type) {
    is TdApi.AuthenticationCodeTypeTelegramMessage -> "Telegram app"
    is TdApi.AuthenticationCodeTypeSms -> "SMS"
    is TdApi.AuthenticationCodeTypeCall -> "Phone call"
    is TdApi.AuthenticationCodeTypeFlashCall -> "Flash call"
    is TdApi.AuthenticationCodeTypeMissedCall -> "Missed call"
    is TdApi.AuthenticationCodeTypeFragment -> "Fragment"
    else -> "Telegram"
}

internal fun TelegramDriveRepository.extractAuthCodeLength(type: TdApi.AuthenticationCodeType): Int = when (type) {
    is TdApi.AuthenticationCodeTypeTelegramMessage -> type.length
    is TdApi.AuthenticationCodeTypeSms -> type.length
    is TdApi.AuthenticationCodeTypeCall -> type.length
    is TdApi.AuthenticationCodeTypeMissedCall -> type.length
    is TdApi.AuthenticationCodeTypeFragment -> type.length
    else -> 5
}

fun TelegramDriveRepository.submitPhoneNumber(phoneNumber: String) {
    val cleaned = phoneNumber.trim()
    if (cleaned.length < 6) {
        _authError.value = "Enter your phone number in international format (e.g. +919876543210)."
        return
    }
    _authError.value = null
    _authDetails.update { it.copy(phoneNumber = cleaned, isSubmitting = true) }
    gateway.send(TdApi.SetAuthenticationPhoneNumber(cleaned, null)) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            _authDetails.update { it.copy(isSubmitting = false) }
        }
    }
}

fun TelegramDriveRepository.requestQrLogin() {
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = true) }
    val otherUserIds = TelegramDriveGraph.accountsFlow(context).value
        .filter { it.id != accountId && it.isAuthorized && it.userId > 0L }
        .map { it.userId }
        .toLongArray()
    gateway.send(TdApi.RequestQrCodeAuthentication(otherUserIds)) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            _authDetails.update { it.copy(isSubmitting = false) }
        }
    }
}

fun TelegramDriveRepository.switchToPhoneLogin() {
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = false, qrLink = "") }
    _authStep.value = TelegramAuthStep.NEED_PHONE_NUMBER
}

fun TelegramDriveRepository.editPhoneNumber() {
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = false) }
    _authStep.value = TelegramAuthStep.NEED_PHONE_NUMBER
}

fun TelegramDriveRepository.resendAuthCode() {
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = true) }
    gateway.send(TdApi.ResendAuthenticationCode()) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
        }
        _authDetails.update { it.copy(isSubmitting = false) }
    }
}

fun TelegramDriveRepository.submitEmailAddress(email: String) {
    val cleaned = email.trim()
    if (cleaned.isEmpty() || !cleaned.contains("@")) {
        _authError.value = "Enter a valid email address."
        return
    }
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = true) }
    gateway.send(TdApi.SetAuthenticationEmailAddress(cleaned)) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            _authDetails.update { it.copy(isSubmitting = false) }
        }
    }
}

fun TelegramDriveRepository.submitEmailCode(code: String) {
    val cleaned = code.trim()
    if (cleaned.isEmpty()) {
        _authError.value = "Enter the email verification code."
        return
    }
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = true) }
    gateway.send(TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(cleaned))) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            _authDetails.update { it.copy(isSubmitting = false) }
        }
    }
}

fun TelegramDriveRepository.resendEmailCode() {
    _authError.value = null
    gateway.send(TdApi.ResendEmailAddressVerificationCode()) { result ->
        if (result is TdApi.Error) _authError.value = result.message
    }
}

fun TelegramDriveRepository.submitAuthCode(code: String) {
    val cleaned = code.trim()
    if (cleaned.isEmpty()) {
        _authError.value = "Enter the verification code sent to Telegram."
        return
    }
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = true) }
    gateway.send(TdApi.CheckAuthenticationCode(cleaned)) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            _authDetails.update { it.copy(isSubmitting = false) }
        }
    }
}

fun TelegramDriveRepository.submitTwoFactorPassword(password: String) {
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = true) }
    gateway.send(TdApi.CheckAuthenticationPassword(password)) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            _authDetails.update { it.copy(isSubmitting = false) }
        }
    }
}

fun TelegramDriveRepository.requestPasswordRecovery(onResult: (Boolean, String?) -> Unit) {
    _authError.value = null
    gateway.send(TdApi.RequestAuthenticationPasswordRecovery()) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            onResult(false, result.message)
        } else {
            val pattern = _authDetails.value.recoveryEmailPattern.ifBlank { "your recovery email" }
            onResult(true, "Recovery code sent to $pattern.")
        }
    }
}

fun TelegramDriveRepository.recoverTwoFactorPassword(recoveryCode: String, newPassword: String, newHint: String) {
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = true) }
    gateway.send(
        TdApi.RecoverAuthenticationPassword(recoveryCode.trim(), newPassword, newHint.trim())
    ) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            _authDetails.update { it.copy(isSubmitting = false) }
        }
    }
}

fun TelegramDriveRepository.submitRegistration(firstName: String, lastName: String) {
    val fn = firstName.trim()
    if (fn.isEmpty()) {
        _authError.value = "Enter your first name."
        return
    }
    _authError.value = null
    _authDetails.update { it.copy(isSubmitting = true) }
    gateway.send(TdApi.RegisterUser(fn, lastName.trim(), false)) { result ->
        if (result is TdApi.Error) {
            _authError.value = result.message
            _authDetails.update { it.copy(isSubmitting = false) }
        }
    }
}

fun TelegramDriveRepository.openCustomApiCredentials() {
    _authError.value = null
    _authStep.value = TelegramAuthStep.NEED_API_CREDENTIALS
}

fun TelegramDriveRepository.clearApiCredentials() {
    _authError.value = null
    secureStore.clearApiCredentials()
    sessionVault.lock()
    runCatching {
        TelegramDriveFileUtils.clearScopedTempCache(context, clearPreview = true, clearStagingAndParts = true, accountId = accountId)
    }
    _authStep.value = TelegramAuthStep.NEED_API_CREDENTIALS
    gateway.send(TdApi.LogOut())
}

internal fun TelegramDriveRepository.refreshAccountProfileMetadata() {
    if (!gateway.isAvailable) return
    gateway.send(TdApi.GetMe()) { result ->
        if (result is TdApi.User) {
            val displayName = listOf(result.firstName, result.lastName)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val username = result.usernames?.activeUsernames?.firstOrNull()
            val phone = result.phoneNumber.takeIf { it.isNotBlank() }?.let {
                if (it.startsWith("+")) it else "+$it"
            }
            val photoFile = result.profilePhoto?.small
            val existingPhotoPath = photoFile?.local?.path
                ?.takeIf { photoFile.local?.isDownloadingCompleted == true && it.isNotBlank() && File(it).exists() }
            TelegramDriveGraph.updateAccountProfile(
                context = context,
                accountId = accountId,
                userId = result.id,
                displayName = displayName,
                username = username,
                phoneNumber = phone,
                isAuthorized = true,
                profilePhotoPath = existingPhotoPath
            )
            if (existingPhotoPath == null && photoFile != null && photoFile.id != 0) {
                gateway.send(TdApi.DownloadFile(photoFile.id, 16, 0L, 0L, true)) { dlRes ->
                    val downloadedPath = (dlRes as? TdApi.File)?.local?.path
                        ?.takeIf { it.isNotBlank() && File(it).exists() }
                    if (downloadedPath != null) {
                        TelegramDriveGraph.updateAccountProfile(
                            context = context,
                            accountId = accountId,
                            userId = result.id,
                            displayName = displayName,
                            username = username,
                            phoneNumber = phone,
                            isAuthorized = true,
                            profilePhotoPath = downloadedPath
                        )
                    }
                }
            }
        }
    }
}

fun TelegramDriveRepository.logout() {
    _authError.value = null
    sessionVault.lock()
    savedMessagesChatId = 0L
    _savedMessagesChatIdFlow.value = 0L
    runCatching {
        TelegramDriveFileUtils.clearScopedTempCache(
            context,
            clearPreview = true,
            clearStagingAndParts = true,
            accountId = accountId
        )
    }
    gateway.send(TdApi.LogOut()) { _ ->
        TelegramDriveGraph.removeAccount(context, accountId)
    }
}

