package com.amresalehin.emre.files.telegram

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.ui.EmreTextField

@Composable
internal fun TelegramDriveAuthView(
    step: TelegramAuthStep,
    error: String?,
    onSaveApi: (Int, String) -> Unit,
    onSubmitPhone: (String) -> Unit,
    onSubmitCode: (String) -> Unit,
    onSubmitPassword: (String) -> Unit,
    onResetApi: () -> Unit,
    showResetApi: Boolean = true,
    canCancelAddAccount: Boolean = false,
    onCancelAddAccount: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var apiIdText by remember { mutableStateOf("") }
    var apiHashText by remember { mutableStateOf("") }
    var phoneText by remember { mutableStateOf("") }
    var codeText by remember { mutableStateOf("") }
    var passwordText by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(64.dp)
        ) {
            Icon(
                imageVector = TelegramDriveIcons.TelegramLogo,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(16.dp)
            )
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = if (canCancelAddAccount) "Add Telegram Account" else "Telegram Drive",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(Modifier.height(20.dp))

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (step) {
                    TelegramAuthStep.INITIALIZING -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Connecting to Telegram...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }

                    TelegramAuthStep.UNAVAILABLE -> {
                        Text(
                            text = error ?: "TDLib native library is unavailable on this device.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                    }

                    TelegramAuthStep.NEED_API_CREDENTIALS -> {
                        Text(
                            text = "API Credentials",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = apiIdText,
                            onValueChange = { apiIdText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("API ID") },
                            placeholder = { Text("From my.telegram.org") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = apiHashText,
                            onValueChange = { apiHashText = it.trim() },
                            label = { Text("API Hash") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TelegramPrimaryPillButton(
                            label = "Continue",
                            enabled = apiIdText.isNotEmpty() && apiHashText.isNotBlank(),
                            onClick = {
                                val parsed = apiIdText.toIntOrNull() ?: 0
                                onSaveApi(parsed, apiHashText)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    TelegramAuthStep.NEED_PHONE_NUMBER -> {
                        Text(
                            text = "Phone Number",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = phoneText,
                            onValueChange = { phoneText = it },
                            label = { Text("Phone (+country code)") },
                            placeholder = { Text("+919876543210") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier.fillMaxWidth()
                        )
                        TelegramPrimaryPillButton(
                            label = "Send Code",
                            enabled = phoneText.trim().length >= 6,
                            onClick = { onSubmitPhone(phoneText) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (showResetApi) {
                            TextButton(onClick = onResetApi) {
                                Text("Change API credentials")
                            }
                        }
                    }

                    TelegramAuthStep.NEED_AUTH_CODE -> {
                        Text(
                            text = "Verification Code",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = codeText,
                            onValueChange = { codeText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("OTP Code") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        TelegramPrimaryPillButton(
                            label = "Verify",
                            enabled = codeText.length >= 4,
                            onClick = { onSubmitCode(codeText) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    TelegramAuthStep.NEED_PASSWORD -> {
                        Text(
                            text = "Two-Step Verification",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = passwordText,
                            onValueChange = { passwordText = it },
                            label = { Text("Telegram 2FA Password") },
                            leadingIcon = { Icon(Icons.Outlined.Lock, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = null
                                    )
                                }
                            },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TelegramPrimaryPillButton(
                            label = "Sign In",
                            enabled = passwordText.isNotEmpty(),
                            onClick = { onSubmitPassword(passwordText) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    TelegramAuthStep.READY -> Unit
                }

                if (!error.isNullOrBlank() && step != TelegramAuthStep.UNAVAILABLE) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (canCancelAddAccount && onCancelAddAccount != null) {
                    TextButton(onClick = onCancelAddAccount) {
                        Text("Cancel")
                    }
                }
            }
        }
    }
}

@Composable
internal fun TelegramPrimaryPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (enabled) {
            MaterialTheme.colorScheme.inverseSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (enabled) {
            MaterialTheme.colorScheme.inverseOnSurface
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = modifier.height(44.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
