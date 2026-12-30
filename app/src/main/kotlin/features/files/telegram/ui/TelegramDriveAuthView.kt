package com.amresalehin.emre.files.telegram

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.amresalehin.emre.core.ui.EmreTextField
import kotlinx.coroutines.delay

private data class TelegramCountryDialCode(
    val name: String,
    val iso: String,
    val dialCode: String
)

private val TELEGRAM_COUNTRIES = listOf(
    TelegramCountryDialCode("India", "IN", "+91"),
    TelegramCountryDialCode("United States", "US", "+1"),
    TelegramCountryDialCode("United Kingdom", "GB", "+44"),
    TelegramCountryDialCode("Canada", "CA", "+1"),
    TelegramCountryDialCode("Australia", "AU", "+61"),
    TelegramCountryDialCode("United Arab Emirates", "AE", "+971"),
    TelegramCountryDialCode("Singapore", "SG", "+65"),
    TelegramCountryDialCode("Germany", "DE", "+49"),
    TelegramCountryDialCode("France", "FR", "+33"),
    TelegramCountryDialCode("Italy", "IT", "+39"),
    TelegramCountryDialCode("Spain", "ES", "+34"),
    TelegramCountryDialCode("Netherlands", "NL", "+31"),
    TelegramCountryDialCode("Brazil", "BR", "+55"),
    TelegramCountryDialCode("Mexico", "MX", "+52"),
    TelegramCountryDialCode("Russia", "RU", "+7"),
    TelegramCountryDialCode("Ukraine", "UA", "+380"),
    TelegramCountryDialCode("Poland", "PL", "+48"),
    TelegramCountryDialCode("Turkey", "TR", "+90"),
    TelegramCountryDialCode("Saudi Arabia", "SA", "+966"),
    TelegramCountryDialCode("Qatar", "QA", "+974"),
    TelegramCountryDialCode("Bangladesh", "BD", "+880"),
    TelegramCountryDialCode("Pakistan", "PK", "+92"),
    TelegramCountryDialCode("Nepal", "NP", "+977"),
    TelegramCountryDialCode("Sri Lanka", "LK", "+94"),
    TelegramCountryDialCode("Indonesia", "ID", "+62"),
    TelegramCountryDialCode("Malaysia", "MY", "+60"),
    TelegramCountryDialCode("Philippines", "PH", "+63"),
    TelegramCountryDialCode("Thailand", "TH", "+66"),
    TelegramCountryDialCode("Vietnam", "VN", "+84"),
    TelegramCountryDialCode("Japan", "JP", "+81"),
    TelegramCountryDialCode("South Korea", "KR", "+82"),
    TelegramCountryDialCode("China", "CN", "+86"),
    TelegramCountryDialCode("Hong Kong", "HK", "+852"),
    TelegramCountryDialCode("Taiwan", "TW", "+886"),
    TelegramCountryDialCode("South Africa", "ZA", "+27"),
    TelegramCountryDialCode("Nigeria", "NG", "+234"),
    TelegramCountryDialCode("Egypt", "EG", "+20"),
    TelegramCountryDialCode("Kenya", "KE", "+254"),
    TelegramCountryDialCode("Argentina", "AR", "+54"),
    TelegramCountryDialCode("Colombia", "CO", "+57"),
    TelegramCountryDialCode("Chile", "CL", "+56"),
    TelegramCountryDialCode("Sweden", "SE", "+46"),
    TelegramCountryDialCode("Norway", "NO", "+47"),
    TelegramCountryDialCode("Switzerland", "CH", "+41"),
    TelegramCountryDialCode("Austria", "AT", "+43"),
    TelegramCountryDialCode("Belgium", "BE", "+32"),
    TelegramCountryDialCode("Ireland", "IE", "+353"),
    TelegramCountryDialCode("Portugal", "PT", "+351"),
    TelegramCountryDialCode("New Zealand", "NZ", "+64"),
    TelegramCountryDialCode("Israel", "IL", "+972")
)

@Composable
internal fun TelegramDriveAuthView(
    step: TelegramAuthStep,
    details: TelegramAuthDetails = TelegramAuthDetails(),
    error: String?,
    onSaveApi: (Int, String) -> Unit,
    onSubmitPhone: (String) -> Unit,
    onRequestQrLogin: () -> Unit = {},
    onSwitchToPhoneLogin: () -> Unit = {},
    onSubmitCode: (String) -> Unit,
    onResendCode: () -> Unit = {},
    onEditPhoneNumber: () -> Unit = {},
    onSubmitEmailAddress: (String) -> Unit = {},
    onSubmitEmailCode: (String) -> Unit = {},
    onResendEmailCode: () -> Unit = {},
    onSubmitPassword: (String) -> Unit,
    onRequestPasswordRecovery: ((Boolean, String?) -> Unit) -> Unit = { it(false, null) },
    onRecoverPassword: (String, String, String) -> Unit = { _, _, _ -> },
    onSubmitRegistration: (String, String) -> Unit = { _, _ -> },
    onResetApi: () -> Unit,
    onOpenCustomApi: () -> Unit = onResetApi,
    showResetApi: Boolean = true,
    canCancelAddAccount: Boolean = false,
    onCancelAddAccount: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var apiIdText by remember { mutableStateOf("") }
    var apiHashText by remember { mutableStateOf("") }
    var selectedCountry by remember { mutableStateOf(TELEGRAM_COUNTRIES.first()) }
    var showCountryPicker by remember { mutableStateOf(false) }
    var phoneText by remember { mutableStateOf("") }
    var codeText by remember { mutableStateOf("") }
    var emailText by remember { mutableStateOf("") }
    var emailCodeText by remember { mutableStateOf("") }
    var passwordText by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var showRecoveryMode by remember { mutableStateOf(false) }
    var recoveryCodeSent by remember { mutableStateOf(false) }
    var recoveryStatusMsg by remember { mutableStateOf<String?>(null) }
    var recoveryCodeText by remember { mutableStateOf("") }
    var recoveryNewPassword by remember { mutableStateOf("") }
    var recoveryNewHint by remember { mutableStateOf("") }
    var firstNameText by remember { mutableStateOf("") }
    var lastNameText by remember { mutableStateOf("") }
    var copiedQrHint by remember { mutableStateOf(false) }

    // Live countdown for Resend Code button
    var resendRemaining by remember(step, details.resendTimeoutSeconds, details.codeTypeLabel) {
        mutableIntStateOf(details.resendTimeoutSeconds.coerceAtLeast(0))
    }
    LaunchedEffect(step, details.resendTimeoutSeconds, details.codeTypeLabel) {
        if (step == TelegramAuthStep.NEED_AUTH_CODE) {
            codeText = ""
            while (resendRemaining > 0) {
                delay(1000L)
                resendRemaining = (resendRemaining - 1).coerceAtLeast(0)
            }
        }
    }
    LaunchedEffect(step) {
        if (step != TelegramAuthStep.NEED_PASSWORD) {
            showRecoveryMode = false
            recoveryCodeSent = false
            recoveryStatusMsg = null
            passwordText = ""
        }
        if (step != TelegramAuthStep.NEED_QR_CONFIRMATION) {
            copiedQrHint = false
        }
    }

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

        Spacer(Modifier.height(14.dp))

        Text(
            text = if (canCancelAddAccount) "Add Telegram Account" else "Telegram Drive",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(Modifier.height(18.dp))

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
                        Text(
                            text = "Create an app at my.telegram.org to obtain your API ID and Hash.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                            enabled = !details.isSubmitting && apiIdText.isNotEmpty() && apiHashText.isNotBlank(),
                            onClick = {
                                val parsed = apiIdText.toIntOrNull() ?: 0
                                onSaveApi(parsed, apiHashText)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    TelegramAuthStep.NEED_PHONE_NUMBER -> {
                        Text(
                            text = "Sign in to Telegram",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Confirm your country code and enter your phone number, or scan a QR code from another Telegram device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Country selector pill
                        Surface(
                            onClick = { showCountryPicker = true },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${selectedCountry.name} (${selectedCountry.dialCode})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Icon(
                                    imageVector = Icons.Outlined.KeyboardArrowDown,
                                    contentDescription = "Select country",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        EmreTextField(
                            value = phoneText,
                            onValueChange = { raw ->
                                val cleaned = raw.filter { it.isDigit() || it == '+' || it == ' ' || it == '-' }
                                phoneText = cleaned
                            },
                            label = { Text("Phone Number") },
                            placeholder = { Text("98765 43210") },
                            prefix = if (!phoneText.trimStart().startsWith("+")) {
                                { Text("${selectedCountry.dialCode} ") }
                            } else null,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            modifier = Modifier.fillMaxWidth()
                        )

                        val formattedPhone = remember(phoneText, selectedCountry) {
                            val trimmed = phoneText.trim().replace(" ", "").replace("-", "")
                            when {
                                trimmed.isEmpty() -> ""
                                trimmed.startsWith("+") -> trimmed
                                else -> "${selectedCountry.dialCode}$trimmed"
                            }
                        }

                        TelegramPrimaryPillButton(
                            label = if (details.isSubmitting) "Sending..." else "Continue",
                            enabled = !details.isSubmitting && formattedPhone.length >= 7,
                            onClick = { onSubmitPhone(formattedPhone) },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Text(
                                text = "or",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }

                        // Standard Telegram QR Code login option
                        Surface(
                            onClick = onRequestQrLogin,
                            enabled = !details.isSubmitting,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.QrCode2,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Log in by QR Code",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        if (showResetApi) {
                            TextButton(onClick = onOpenCustomApi) {
                                Text("Change API credentials")
                            }
                        }
                    }

                    TelegramAuthStep.NEED_QR_CONFIRMATION -> {
                        Text(
                            text = "Scan QR Code",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center
                        )
                        if (details.qrLink.isNotBlank()) {
                            TelegramQrCodeBox(
                                content = details.qrLink,
                                size = 210.dp
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "1. Open Telegram on another logged-in device",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "2. Go to Settings → Devices → Link Desktop Device",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "3. Point the scanner at this QR code",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (details.qrLink.isNotBlank()) {
                            Surface(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Telegram Login", details.qrLink))
                                    copiedQrHint = true
                                },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                                modifier = Modifier.height(38.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (copiedQrHint) "Login link copied" else "Copy login link",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                        TextButton(onClick = onSwitchToPhoneLogin) {
                            Text("Log in by Phone Number")
                        }
                    }

                    TelegramAuthStep.NEED_EMAIL_ADDRESS -> {
                        Text(
                            text = "Login Email",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Telegram requires an email address to verify your login.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = emailText,
                            onValueChange = { emailText = it.trim() },
                            label = { Text("Email Address") },
                            leadingIcon = { Icon(Icons.Outlined.Email, contentDescription = null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.fillMaxWidth()
                        )
                        TelegramPrimaryPillButton(
                            label = if (details.isSubmitting) "Sending..." else "Continue",
                            enabled = !details.isSubmitting && emailText.contains("@") && emailText.contains("."),
                            onClick = { onSubmitEmailAddress(emailText) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = onEditPhoneNumber) {
                            Text("Back to Phone Number")
                        }
                    }

                    TelegramAuthStep.NEED_EMAIL_CODE -> {
                        Text(
                            text = "Email Verification Code",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = if (details.emailAddressPattern.isNotBlank()) {
                                "Enter the code sent to ${details.emailAddressPattern}."
                            } else {
                                "Enter the verification code sent to your email."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = emailCodeText,
                            onValueChange = { emailCodeText = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Email Code") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        TelegramPrimaryPillButton(
                            label = if (details.isSubmitting) "Verifying..." else "Verify",
                            enabled = !details.isSubmitting && emailCodeText.length >= 4,
                            onClick = { onSubmitEmailCode(emailCodeText) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            TextButton(onClick = onResendEmailCode) {
                                Text("Resend email")
                            }
                            TextButton(onClick = onEditPhoneNumber) {
                                Text("Change number")
                            }
                        }
                    }

                    TelegramAuthStep.NEED_AUTH_CODE -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = details.phoneNumber.ifBlank { "Verification Code" },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val deliveryDesc = when {
                                    details.codeTypeLabel.isNotBlank() ->
                                        "Code sent via ${details.codeTypeLabel}"
                                    else -> "Enter the verification code from Telegram"
                                }
                                Text(
                                    text = deliveryDesc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = onEditPhoneNumber) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit phone number",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        EmreTextField(
                            value = codeText,
                            onValueChange = { raw ->
                                val digits = raw.filter { ch -> ch.isDigit() }
                                codeText = digits
                                if (details.codeLength > 0 && digits.length == details.codeLength && !details.isSubmitting) {
                                    onSubmitCode(digits)
                                }
                            },
                            label = {
                                Text(
                                    if (details.codeLength > 0) "${details.codeLength}-digit Code" else "OTP Code"
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        TelegramPrimaryPillButton(
                            label = if (details.isSubmitting) "Verifying..." else "Verify",
                            enabled = !details.isSubmitting && codeText.length >= 4,
                            onClick = { onSubmitCode(codeText) },
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Resend code with countdown + Edit phone number
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val nextLabel = details.nextCodeTypeLabel?.let { " via $it" }.orEmpty()
                            if (resendRemaining > 0) {
                                val mins = resendRemaining / 60
                                val secs = resendRemaining % 60
                                Text(
                                    text = "Resend$nextLabel in %d:%02d".format(mins, secs),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                TextButton(
                                    enabled = !details.isSubmitting,
                                    onClick = onResendCode
                                ) {
                                    Text("Resend code$nextLabel")
                                }
                            }
                            TextButton(onClick = onEditPhoneNumber) {
                                Text("Wrong number?")
                            }
                        }
                    }

                    TelegramAuthStep.NEED_PASSWORD -> {
                        if (!showRecoveryMode) {
                            Text(
                                text = "Two-Step Verification",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "Your account is protected with an additional cloud password.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (details.passwordHint.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "Hint: ${details.passwordHint}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                            EmreTextField(
                                value = passwordText,
                                onValueChange = { passwordText = it },
                                label = { Text("Cloud Password") },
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
                                label = if (details.isSubmitting) "Signing in..." else "Sign In",
                                enabled = !details.isSubmitting && passwordText.isNotEmpty(),
                                onClick = { onSubmitPassword(passwordText) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                TextButton(
                                    onClick = {
                                        showRecoveryMode = true
                                        if (details.hasRecoveryEmail && !recoveryCodeSent) {
                                            onRequestPasswordRecovery { ok, msg ->
                                                recoveryCodeSent = ok
                                                recoveryStatusMsg = msg
                                            }
                                        }
                                    }
                                ) {
                                    Text("Forgot password?")
                                }
                                TextButton(onClick = onEditPhoneNumber) {
                                    Text("Use other number")
                                }
                            }
                        } else {
                            Text(
                                text = "Password Recovery",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (details.hasRecoveryEmail) {
                                val emailDesc = details.recoveryEmailPattern.ifBlank { "your recovery email" }
                                Text(
                                    text = recoveryStatusMsg ?: "Enter the recovery code sent to $emailDesc.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                EmreTextField(
                                    value = recoveryCodeText,
                                    onValueChange = { recoveryCodeText = it.filter { ch -> ch.isDigit() } },
                                    label = { Text("Recovery Code") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                EmreTextField(
                                    value = recoveryNewPassword,
                                    onValueChange = { recoveryNewPassword = it },
                                    label = { Text("New Password (optional)") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                EmreTextField(
                                    value = recoveryNewHint,
                                    onValueChange = { recoveryNewHint = it },
                                    label = { Text("New Hint (optional)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                TelegramPrimaryPillButton(
                                    label = "Recover & Sign In",
                                    enabled = !details.isSubmitting && recoveryCodeText.length >= 4,
                                    onClick = {
                                        onRecoverPassword(recoveryCodeText, recoveryNewPassword, recoveryNewHint)
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                Text(
                                    text = "No recovery email is configured on this Telegram account. Reset your 2FA password from an existing Telegram app session or sign in with another account.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            TextButton(onClick = { showRecoveryMode = false }) {
                                Text("Back to password")
                            }
                        }
                    }

                    TelegramAuthStep.NEED_REGISTRATION -> {
                        Text(
                            text = "Complete Registration",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "Enter your name to finish creating your Telegram account.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = firstNameText,
                            onValueChange = { firstNameText = it },
                            label = { Text("First Name") },
                            leadingIcon = { Icon(Icons.Outlined.Person, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        EmreTextField(
                            value = lastNameText,
                            onValueChange = { lastNameText = it },
                            label = { Text("Last Name (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TelegramPrimaryPillButton(
                            label = "Sign Up",
                            enabled = !details.isSubmitting && firstNameText.trim().isNotEmpty(),
                            onClick = { onSubmitRegistration(firstNameText, lastNameText) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = onEditPhoneNumber) {
                            Text("Back to Phone Number")
                        }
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

    if (showCountryPicker) {
        var countryQuery by remember { mutableStateOf("") }
        val filteredCountries = remember(countryQuery) {
            val q = countryQuery.trim().lowercase()
            if (q.isEmpty()) {
                TELEGRAM_COUNTRIES
            } else {
                TELEGRAM_COUNTRIES.filter {
                    it.name.lowercase().contains(q) ||
                        it.dialCode.contains(q) ||
                        it.iso.lowercase().contains(q)
                }
            }
        }
        AlertDialog(
            onDismissRequest = { showCountryPicker = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("Select Country") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    EmreTextField(
                        value = countryQuery,
                        onValueChange = { countryQuery = it },
                        placeholder = { Text("Search country or code") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(filteredCountries, key = { "${it.iso}_${it.dialCode}" }) { country ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedCountry = country
                                        showCountryPicker = false
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = country.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = country.dialCode,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showCountryPicker = false }) { Text("Close") }
            }
        )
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
