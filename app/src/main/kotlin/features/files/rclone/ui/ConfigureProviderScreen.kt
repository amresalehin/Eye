package com.amresalehin.emre.files.rclone

import com.amresalehin.emre.core.ui.EmreTextField
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import com.amresalehin.emre.files.explorer.FileToolFloatingTopBar
import com.amresalehin.emre.files.explorer.FileToolScrollableChoicePillRow
import com.amresalehin.emre.gallery.home.HomeFastScrollStateScrollbar

@Composable
internal fun RcloneConfigureProviderScreen(
    preset: RcloneProviderPreset,
    editingRemoteName: String? = null,
    initialParams: Map<String, String> = emptyMap(),
    isVisible: Boolean = true,
    onBack: () -> Unit,
    onImportConfig: () -> Unit,
    onMessage: (String) -> Unit,
    onCompleted: (remoteName: String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEditMode = editingRemoteName != null

    var remoteName by remember(preset, editingRemoteName) {
        mutableStateOf(editingRemoteName ?: preset.defaultRemoteName)
    }
    val initialSavedOAuthCreds = remember(preset, editingRemoteName) {
        if (preset.requiresOAuth) RcloneEngine.loadOAuthClientCredentials(context, preset.type)
        else "" to ""
    }
    var savedClientId by remember(preset, editingRemoteName) { mutableStateOf(initialSavedOAuthCreds.first) }
    var savedClientSecret by remember(preset, editingRemoteName) { mutableStateOf(initialSavedOAuthCreds.second) }
    val hasSavedOAuthCreds = savedClientId.isNotBlank() || savedClientSecret.isNotBlank()

    val initialFieldSnapshot = remember(preset, editingRemoteName, initialParams) {
        buildMap<String, String> {
            preset.fields.forEach { spec ->
                val initial = when {
                    isEditMode && spec.key in RcloneEngine.OBSCURED_PASSWORD_KEYS -> ""
                    initialParams.containsKey(spec.key) -> initialParams[spec.key].orEmpty()
                    !isEditMode && preset.requiresOAuth && spec.key == "client_id" && initialSavedOAuthCreds.first.isNotBlank() -> initialSavedOAuthCreds.first
                    !isEditMode && preset.requiresOAuth && spec.key == "client_secret" && initialSavedOAuthCreds.second.isNotBlank() -> initialSavedOAuthCreds.second
                    else -> spec.defaultValue
                }
                put(spec.key, initial)
            }
            initialParams.forEach { (k, v) ->
                if (!containsKey(k) && !(isEditMode && k in RcloneEngine.OBSCURED_PASSWORD_KEYS)) {
                    put(k, v)
                }
            }
        }
    }
    val fieldValues = remember(preset, editingRemoteName, initialParams) {
        mutableStateMapOf<String, String>().apply { putAll(initialFieldSnapshot) }
    }
    val secretVisibility = remember(preset, editingRemoteName) { mutableStateMapOf<String, Boolean>() }

    val isGoogleOAuth = preset.type == "drive" || preset.type == "googlephotos"
    val primaryFields = remember(preset) {
        if (preset.requiresOAuth) preset.fields.filter { it.key != "client_id" && it.key != "client_secret" }
        else preset.fields
    }
    val advancedOAuthFields = remember(preset) {
        if (preset.requiresOAuth) preset.fields.filter { it.key == "client_id" || it.key == "client_secret" }
        else emptyList()
    }
    var showAdvancedOptions by remember(preset, isEditMode) {
        mutableStateOf(isGoogleOAuth || initialParams.containsKey("client_id") || hasSavedOAuthCreds)
    }

    var wizardStep by remember(preset, editingRemoteName) { mutableStateOf<RcloneConfigStep?>(null) }
    var wizardAnswer by remember(preset, editingRemoteName) { mutableStateOf("") }
    var isWorking by remember(preset, editingRemoteName) { mutableStateOf(false) }
    var workingAction by remember(preset, editingRemoteName) { mutableStateOf<String?>(null) }

    val currentClientId = fieldValues["client_id"].orEmpty().trim()
    val currentClientSecret = fieldValues["client_secret"].orEmpty().trim()
    val hasEnteredOAuthCreds = currentClientId.isNotEmpty() || currentClientSecret.isNotEmpty()
    val oauthCredsMatchSaved = hasSavedOAuthCreds &&
        currentClientId == savedClientId &&
        currentClientSecret == savedClientSecret

    val hasFormChanges = !isEditMode || fieldValues.any { (k, v) ->
        v.trim() != initialFieldSnapshot[k].orEmpty().trim()
    }
    val missingRequiredFields = preset.fields.filter { spec ->
        spec.required &&
            !(isEditMode && spec.key in RcloneEngine.OBSCURED_PASSWORD_KEYS) &&
            fieldValues[spec.key].isNullOrBlank()
    }
    val canSubmitConfig = !isWorking && RcloneEngine.isValidRemoteName(remoteName) && missingRequiredFields.isEmpty()

    fun persistOAuthClientIfPresent() {
        if (!preset.requiresOAuth) return
        if (currentClientId.isNotEmpty() || currentClientSecret.isNotEmpty()) {
            RcloneEngine.saveOAuthClientCredentials(context, preset.type, currentClientId, currentClientSecret)
            savedClientId = currentClientId
            savedClientSecret = currentClientSecret
        }
    }

    var capturedAuthUrl by remember(preset, editingRemoteName) { mutableStateOf<String?>(null) }
    var activeOAuthJob by remember(preset, editingRemoteName) { mutableStateOf<Job?>(null) }

    fun openExternalBrowserUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            onMessage("Open in browser: $url")
        }
    }

    fun copyUrlToClipboard(url: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("Rclone OAuth URL", url))
        onMessage("Copied sign-in link")
    }

    fun stopActiveOAuth() {
        val job = activeOAuthJob
        activeOAuthJob = null
        job?.cancel()
        if (isWorking) {
            scope.launch { runCatching { RcloneEngine.stopOAuthServer(context) } }
        }
        isWorking = false
        capturedAuthUrl = null
    }

    fun handleBack() {
        if (wizardStep != null) {
            wizardStep = null
        } else {
            stopActiveOAuth()
            onBack()
        }
    }

    fun handleStep(step: RcloneConfigStep) {
        isWorking = false
        capturedAuthUrl = null
        activeOAuthJob = null
        if (step.isComplete) {
            wizardStep = null
            onCompleted(remoteName.trim())
        } else {
            wizardStep = step
            wizardAnswer = when {
                step.defaultValue.isNotBlank() -> step.defaultValue
                step.isBoolOption -> "false"
                step.examples.isNotEmpty() -> step.examples.first().value
                else -> ""
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopActiveOAuth()
        }
    }

    BackHandler(enabled = isVisible, onBack = ::handleBack)

    val activeStep = wizardStep

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rclone_configure_provider_screen"),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FileToolFloatingTopBar(
                title = when {
                    activeStep != null -> remoteName.trim()
                    isEditMode -> "Edit $editingRemoteName"
                    else -> preset.displayName
                },
                subtitle = if (activeStep == null) {
                    if (isEditMode) preset.displayName else "Configure remote"
                } else preset.displayName,
                onBack = ::handleBack
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                when {
                    activeStep == null -> {
                        RcloneConfigureFormBottomBar(
                            preset = preset,
                            remoteName = remoteName,
                            isEditMode = isEditMode,
                            isWorking = isWorking,
                            workingAction = workingAction,
                            hasFormChanges = hasFormChanges,
                            hasEnteredOAuthCreds = hasEnteredOAuthCreds,
                            missingRequiredFields = missingRequiredFields,
                            canSubmitConfig = canSubmitConfig,
                            onPrimaryClick = {
                                isWorking = true
                                workingAction = when {
                                    isEditMode -> "save"
                                    preset.requiresOAuth -> "oauth"
                                    else -> "create"
                                }
                                persistOAuthClientIfPresent()
                                scope.launch {
                                    when {
                                        isEditMode -> {
                                            RcloneEngine.updateRemote(
                                                context = context,
                                                name = remoteName.trim(),
                                                parameters = fieldValues.toMap()
                                            ).onSuccess {
                                                RcloneServeManager.stopRemoteServer(context, remoteName.trim())
                                                isWorking = false
                                                workingAction = null
                                                onCompleted(remoteName.trim())
                                            }.onFailure { err ->
                                                isWorking = false
                                                workingAction = null
                                                onMessage(err.message ?: "Failed to update remote")
                                            }
                                        }
                                        preset.requiresOAuth -> {
                                            RcloneEngine.startInteractiveCreate(
                                                context = context,
                                                name = remoteName.trim(),
                                                type = preset.type,
                                                parameters = fieldValues.toMap()
                                            ).onSuccess { step ->
                                                workingAction = null
                                                handleStep(step)
                                            }.onFailure { err ->
                                                isWorking = false
                                                workingAction = null
                                                onMessage(err.message ?: "Failed to start OAuth setup")
                                            }
                                        }
                                        else -> {
                                            RcloneEngine.createRemote(
                                                context = context,
                                                name = remoteName.trim(),
                                                type = preset.type,
                                                parameters = fieldValues.toMap()
                                            ).onSuccess {
                                                isWorking = false
                                                workingAction = null
                                                onCompleted(remoteName.trim())
                                            }.onFailure { err ->
                                                isWorking = false
                                                workingAction = null
                                                onMessage(err.message ?: "Failed to create remote")
                                            }
                                        }
                                    }
                                }
                            },
                            onSecondaryClick = {
                                isWorking = true
                                workingAction = if (isEditMode) "reauth" else "save_draft"
                                persistOAuthClientIfPresent()
                                scope.launch {
                                    if (isEditMode) {
                                        RcloneEngine.startInteractiveUpdate(
                                            context = context,
                                            name = remoteName.trim(),
                                            parameters = fieldValues.toMap()
                                        ).onSuccess { step ->
                                            workingAction = null
                                            handleStep(step)
                                        }.onFailure { err ->
                                            isWorking = false
                                            workingAction = null
                                            onMessage(err.message ?: "Failed to start re-authorization")
                                        }
                                    } else {
                                        RcloneEngine.createRemote(
                                            context = context,
                                            name = remoteName.trim(),
                                            type = preset.type,
                                            parameters = fieldValues.toMap()
                                        ).onSuccess {
                                            isWorking = false
                                            workingAction = null
                                            onMessage("Saved ${remoteName.trim()} — edit anytime to sign in")
                                            onCompleted(remoteName.trim())
                                        }.onFailure { err ->
                                            isWorking = false
                                            workingAction = null
                                            onMessage(err.message ?: "Failed to save remote")
                                        }
                                    }
                                }
                            }
                        )
                    }

                    activeStep.isOAuthLocalPrompt -> {
                        RcloneOAuthPromptBottomBar(
                            providerDisplayName = preset.displayName,
                            isWorking = isWorking,
                            onCancel = ::stopActiveOAuth,
                            onSignIn = {
                                isWorking = true
                                capturedAuthUrl = null
                                activeOAuthJob = scope.launch {
                                    try {
                                        val existingToken = if (isEditMode) {
                                            RcloneEngine.getRemoteToken(context, remoteName.trim())
                                        } else null
                                        RcloneEngine.authorizeOAuthInBrowser(
                                            context = context,
                                            name = remoteName.trim(),
                                            state = activeStep.state,
                                            onOpenAuthUrl = { authUrl ->
                                                capturedAuthUrl = authUrl
                                                openExternalBrowserUrl(authUrl)
                                            },
                                            previousToken = existingToken
                                        ).onSuccess { nextStep ->
                                            handleStep(nextStep)
                                        }.onFailure { err ->
                                            isWorking = false
                                            capturedAuthUrl = null
                                            activeOAuthJob = null
                                            onMessage(err.message ?: "OAuth sign-in failed")
                                        }
                                    } catch (_: CancellationException) {
                                        isWorking = false
                                        capturedAuthUrl = null
                                        activeOAuthJob = null
                                    }
                                }
                            }
                        )
                    }

                    else -> {
                        RcloneWizardStepBottomBar(
                            enabled = !isWorking && (!activeStep.required || wizardAnswer.isNotBlank()),
                            isWorking = isWorking,
                            onNext = {
                                isWorking = true
                                scope.launch {
                                    RcloneEngine.continueInteractiveConfig(
                                        context = context,
                                        name = remoteName.trim(),
                                        state = activeStep.state,
                                        resultValue = wizardAnswer
                                    ).onSuccess { nextStep ->
                                        handleStep(nextStep)
                                    }.onFailure { err ->
                                        isWorking = false
                                        onMessage(err.message ?: "Config step failed")
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        val configScrollState = rememberScrollState()
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(configScrollState)
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = innerPadding.calculateTopPadding() + 10.dp,
                        bottom = innerPadding.calculateBottomPadding() + 10.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when {
                    activeStep == null -> {
                        RcloneConfigureFormContent(
                            preset = preset,
                            remoteName = remoteName,
                            onRemoteNameChange = { if (!isEditMode) remoteName = it },
                            isEditMode = isEditMode,
                            isGoogleOAuth = isGoogleOAuth,
                            primaryFields = primaryFields,
                            advancedOAuthFields = advancedOAuthFields,
                            fieldValues = fieldValues,
                            secretVisibility = secretVisibility,
                            showAdvancedOptions = showAdvancedOptions,
                            onToggleAdvancedOptions = { showAdvancedOptions = it },
                            hasEnteredOAuthCreds = hasEnteredOAuthCreds,
                            hasSavedOAuthCreds = hasSavedOAuthCreds,
                            oauthCredsMatchSaved = oauthCredsMatchSaved,
                            onSaveOAuthCreds = {
                                RcloneEngine.saveOAuthClientCredentials(
                                    context = context,
                                    providerType = preset.type,
                                    clientId = currentClientId,
                                    clientSecret = currentClientSecret
                                )
                                savedClientId = currentClientId
                                savedClientSecret = currentClientSecret
                                onMessage("Saved ${preset.displayName} Client ID & Secret for reuse")
                            },
                            onClearOAuthCreds = {
                                RcloneEngine.clearOAuthClientCredentials(context, preset.type)
                                fieldValues["client_id"] = ""
                                fieldValues["client_secret"] = ""
                                savedClientId = ""
                                savedClientSecret = ""
                                onMessage("Cleared saved ${preset.displayName} credentials")
                            },
                            onImportConfig = onImportConfig
                        )
                    }

                    activeStep.isOAuthLocalPrompt -> {
                        RcloneOAuthPromptContent(
                            preset = preset,
                            isWorking = isWorking,
                            capturedAuthUrl = capturedAuthUrl,
                            onOpenBrowser = ::openExternalBrowserUrl,
                            onCopyLink = ::copyUrlToClipboard
                        )
                    }

                    else -> {
                        RcloneWizardStepContent(
                            step = activeStep,
                            wizardAnswer = wizardAnswer,
                            onWizardAnswerChange = { wizardAnswer = it }
                        )
                    }
                }
            }
            HomeFastScrollStateScrollbar(
                scrollState = configScrollState,
                topContentPadding = 10.dp,
                bottomContentPadding = 16.dp,
                thumbColor = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun RcloneProviderFieldInput(
    spec: RcloneFieldSpec,
    value: String,
    onValueChange: (String) -> Unit,
    labelText: String,
    placeholderText: String,
    showSecret: Boolean,
    onToggleSecretVisibility: () -> Unit
) {
    EmreTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(labelText) },
        placeholder = if (placeholderText.isNotEmpty()) { { Text(placeholderText) } } else null,
        singleLine = true,
        visualTransformation = if (spec.isSecret && !showSecret) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (spec.isSecret) {
            {
                IconButton(onClick = onToggleSecretVisibility) {
                    Icon(
                        imageVector = if (showSecret) Icons.Default.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (showSecret) "Hide" else "Show"
                    )
                }
            }
        } else null,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun RcloneConfigureFormBottomBar(
    preset: RcloneProviderPreset,
    remoteName: String,
    isEditMode: Boolean,
    isWorking: Boolean,
    workingAction: String?,
    hasFormChanges: Boolean,
    hasEnteredOAuthCreds: Boolean,
    missingRequiredFields: List<RcloneFieldSpec>,
    canSubmitConfig: Boolean,
    onPrimaryClick: () -> Unit,
    onSecondaryClick: () -> Unit
) {
    val primaryEnabled = canSubmitConfig && (!isEditMode || hasFormChanges)
    val primaryLabel = when {
        isWorking && workingAction == "save" -> "Saving…"
        isWorking && workingAction == "oauth" -> "Preparing ${preset.displayName}…"
        isWorking && workingAction == "create" -> "Creating ${remoteName.trim()}…"
        missingRequiredFields.isNotEmpty() -> "Fill Required Fields"
        isEditMode && !hasFormChanges -> "No Changes"
        isEditMode -> "Save Changes"
        preset.requiresOAuth && hasEnteredOAuthCreds -> "Save & Sign In to ${preset.displayName}"
        preset.requiresOAuth -> "Continue to ${preset.displayName} Sign-In"
        else -> "Create ${remoteName.trim().ifBlank { "Remote" }}"
    }
    val secondaryLabel = when {
        isWorking && workingAction == "reauth" -> "Starting Re-authorization…"
        isWorking && workingAction == "save_draft" -> "Saving ${remoteName.trim()}…"
        isEditMode && hasFormChanges -> "Save & Re-authorize"
        isEditMode -> "Re-authorize ${preset.displayName}"
        else -> "Save Without Sign-In"
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AnimatedVisibility(visible = missingRequiredFields.isNotEmpty()) {
            Text(
                text = "Required: ${missingRequiredFields.joinToString(", ") { it.label }}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Button(
            enabled = primaryEnabled,
            onClick = onPrimaryClick,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface
            ),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            if (isWorking && workingAction in setOf("save", "oauth", "create")) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.inverseOnSurface
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(primaryLabel, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
        }
        if (preset.requiresOAuth) {
            OutlinedButton(
                enabled = canSubmitConfig,
                onClick = onSecondaryClick,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().height(46.dp)
            ) {
                if (isWorking && workingAction in setOf("reauth", "save_draft")) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(secondaryLabel, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
            }
        }
    }
}

@Composable
private fun RcloneOAuthPromptBottomBar(
    providerDisplayName: String,
    isWorking: Boolean,
    onCancel: () -> Unit,
    onSignIn: () -> Unit
) {
    if (isWorking) {
        OutlinedButton(
            onClick = onCancel,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Text("Cancel Sign-In")
        }
    } else {
        Button(
            onClick = onSignIn,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface
            ),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Text("Sign in with $providerDisplayName")
        }
    }
}

@Composable
private fun RcloneWizardStepBottomBar(
    enabled: Boolean,
    isWorking: Boolean,
    onNext: () -> Unit
) {
    Button(
        enabled = enabled,
        onClick = onNext,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface
        ),
        modifier = Modifier.fillMaxWidth().height(50.dp)
    ) {
        Text(if (isWorking) "Applying…" else "Next")
    }
}

@Composable
private fun RcloneConfigureFormContent(
    preset: RcloneProviderPreset,
    remoteName: String,
    onRemoteNameChange: (String) -> Unit,
    isEditMode: Boolean,
    isGoogleOAuth: Boolean,
    primaryFields: List<RcloneFieldSpec>,
    advancedOAuthFields: List<RcloneFieldSpec>,
    fieldValues: MutableMap<String, String>,
    secretVisibility: MutableMap<String, Boolean>,
    showAdvancedOptions: Boolean,
    onToggleAdvancedOptions: (Boolean) -> Unit,
    hasEnteredOAuthCreds: Boolean,
    hasSavedOAuthCreds: Boolean,
    oauthCredsMatchSaved: Boolean,
    onSaveOAuthCreds: () -> Unit,
    onClearOAuthCreds: () -> Unit,
    onImportConfig: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        providerIconFor(preset.type),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(preset.displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE))
                Text(
                    text = if (preset.requiresOAuth) "${preset.category} · Authenticates via browser" else "${preset.category} · Type: ${preset.type}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                )
            }
        }
    }

    EmreTextField(
        value = remoteName,
        onValueChange = onRemoteNameChange,
        enabled = !isEditMode,
        label = { Text("Remote name") },
        placeholder = { Text(preset.defaultRemoteName) },
        supportingText = {
            if (!isEditMode && remoteName.isNotBlank() && !RcloneEngine.isValidRemoteName(remoteName)) {
                Text("Use letters, digits, _, ., or - (no spaces or leading -)")
            }
        },
        isError = !isEditMode && remoteName.isNotBlank() && !RcloneEngine.isValidRemoteName(remoteName),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )

    primaryFields.forEach { spec ->
        val isKeptObscuredPassword = isEditMode && spec.key in RcloneEngine.OBSCURED_PASSWORD_KEYS
        val showSecret = secretVisibility[spec.key] == true
        val placeholderText = when {
            isKeptObscuredPassword -> "Leave blank to keep current password"
            spec.placeholder.isNotEmpty() -> spec.placeholder
            else -> ""
        }
        val labelText = if (spec.required && !isKeptObscuredPassword) "${spec.label} *" else spec.label
        RcloneProviderFieldInput(
            spec = spec,
            value = fieldValues[spec.key].orEmpty(),
            onValueChange = { fieldValues[spec.key] = it },
            labelText = labelText,
            placeholderText = placeholderText,
            showSecret = showSecret,
            onToggleSecretVisibility = { secretVisibility[spec.key] = !showSecret }
        )
    }

    if (advancedOAuthFields.isNotEmpty()) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onToggleAdvancedOptions(!showAdvancedOptions) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("Custom OAuth Client ID", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                    }
                    Switch(checked = showAdvancedOptions, onCheckedChange = onToggleAdvancedOptions)
                }

                if (showAdvancedOptions) {
                    if (!preset.oauthHint.isNullOrBlank()) {
                        Text(preset.oauthHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    advancedOAuthFields.forEach { spec ->
                        val showSecret = secretVisibility[spec.key] == true
                        RcloneProviderFieldInput(
                            spec = spec,
                            value = fieldValues[spec.key].orEmpty(),
                            onValueChange = { fieldValues[spec.key] = it },
                            labelText = spec.label,
                            placeholderText = spec.placeholder,
                            showSecret = showSecret,
                            onToggleSecretVisibility = { secretVisibility[spec.key] = !showSecret }
                        )
                    }
                    AnimatedVisibility(visible = hasEnteredOAuthCreds || hasSavedOAuthCreds) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (hasEnteredOAuthCreds) {
                                FilledTonalButton(
                                    enabled = !oauthCredsMatchSaved,
                                    onClick = onSaveOAuthCreds,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        when {
                                            oauthCredsMatchSaved -> "Saved"
                                            hasSavedOAuthCreds -> "Update Saved"
                                            else -> "Save Credentials"
                                        },
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                            if (hasSavedOAuthCreds) {
                                OutlinedButton(
                                    onClick = onClearOAuthCreds,
                                    modifier = if (!hasEnteredOAuthCreds) Modifier.fillMaxWidth() else Modifier
                                ) {
                                    Text(if (!hasEnteredOAuthCreds) "Clear Saved Credentials" else "Clear")
                                }
                            }
                        }
                    }
                    if (isGoogleOAuth && !isEditMode) {
                        OutlinedButton(onClick = onImportConfig, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Or paste existing rclone.conf")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RcloneOAuthPromptContent(
    preset: RcloneProviderPreset,
    isWorking: Boolean,
    capturedAuthUrl: String?,
    onOpenBrowser: (String) -> Unit,
    onCopyLink: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isWorking) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                    } else {
                        Icon(
                            providerIconFor(preset.type),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
            Text(
                text = if (isWorking) {
                    "Waiting for Browser Sign-In"
                } else {
                    "Authorize ${preset.displayName}"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (isWorking) {
                    "Complete sign-in in your browser, then return to this app to finish automatically."
                } else {
                    "Tap below to open ${preset.displayName} sign-in in your browser. Rclone will capture the token automatically over localhost."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            capturedAuthUrl?.let { url ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { onOpenBrowser(url) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Open Browser")
                    }
                    OutlinedButton(
                        onClick = { onCopyLink(url) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Copy Link")
                    }
                }
            }
        }
    }
}

@Composable
private fun RcloneWizardStepContent(
    step: RcloneConfigStep,
    wizardAnswer: String,
    onWizardAnswerChange: (String) -> Unit
) {
    if (step.error.isNotBlank()) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = step.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(12.dp)
            )
        }
    }
    Text(
        text = step.optionHelp.ifBlank { step.optionName },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface
    )
    if (step.isBoolOption) {
        FileToolScrollableChoicePillRow(
            options = listOf("true", "false"),
            selectedOption = wizardAnswer.lowercase(Locale.ROOT).takeIf { it == "true" || it == "false" },
            labelFor = { if (it == "true") "Yes" else "No" },
            onSelect = onWizardAnswerChange
        )
    } else {
        if (step.examples.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                step.examples.forEach { ex ->
                    val selected = wizardAnswer == ex.value
                    Surface(
                        onClick = { onWizardAnswerChange(ex.value) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = ex.help.ifBlank { ex.value },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface
                                )
                                if (ex.help.isNotBlank() && ex.value.isNotBlank() && ex.help != ex.value) {
                                    Text(
                                        text = ex.value,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                    )
                                }
                            }
                            if (selected) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
        if (!step.exclusive || step.examples.isEmpty()) {
            EmreTextField(
                value = wizardAnswer,
                onValueChange = onWizardAnswerChange,
                label = { Text(step.optionName.ifBlank { "Value" }) },
                singleLine = true,
                visualTransformation = if (step.isPassword) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
