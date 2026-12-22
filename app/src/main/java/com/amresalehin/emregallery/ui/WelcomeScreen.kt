package com.amresalehin.emregallery.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.amresalehin.emregallery.R
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.data.preferences.AiConfig
import com.amresalehin.emregallery.data.preferences.isOllamaEndpoint
import com.amresalehin.emregallery.face.BuffaloLFaceEngine
import com.amresalehin.emregallery.face.EnteFaceConstants
import com.amresalehin.emregallery.face.FaceRecognitionSettings
import com.amresalehin.emregallery.ocr.MlKitLanguage
import com.amresalehin.emregallery.ocr.PpOcrV5Engine
import com.amresalehin.emregallery.ocr.PpOcrV5ScriptPack
import com.amresalehin.emregallery.ocr.TesseractModel
import com.amresalehin.emregallery.ocr.TesseractOcr
import com.amresalehin.emregallery.ocr.vlm.DeepReadModel
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ocr.vlm.DeepReadOcrEngine
import kotlinx.coroutines.launch

@Composable
fun WelcomeScreen(
    initialStep: Int = 0,
    onComplete: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val preferencesRepository = remember { PreferencesRepository.getInstance(context.applicationContext) }

    var currentStep by remember { mutableIntStateOf(initialStep) }
    var mediaGranted by remember { mutableStateOf(hasMediaPermission(context)) }
    var notificationGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var allFilesGranted by remember { mutableStateOf(hasAllFilesAccess()) }
    var permissionSequenceActive by remember { mutableStateOf(false) }
    var notificationRequestedOnce by remember { mutableStateOf(false) }
    var mediaRequestedOnce by remember { mutableStateOf(false) }

    fun findHostActivity(ctx: Context): Activity? {
        var current = ctx
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    BackHandler(enabled = currentStep > 0) {
        currentStep--
    }

    // Re-check permissions when coming back to the app (e.g. from system settings)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                mediaGranted = hasMediaPermission(context)
                notificationGranted = hasNotificationPermission(context)
                allFilesGranted = hasAllFilesAccess()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        mediaRequestedOnce = true
        mediaGranted = hasMediaPermission(context)
        if (!mediaGranted) permissionSequenceActive = false
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        notificationRequestedOnce = true
        notificationGranted = isGranted || hasNotificationPermission(context)
        if (!notificationGranted) permissionSequenceActive = false
    }

    val allFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        allFilesGranted = hasAllFilesAccess()
        if (!allFilesGranted) permissionSequenceActive = false
    }

    fun requestMedia() {
        val permissions = when {
            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.ACCESS_MEDIA_LOCATION
            )
            Build.VERSION.SDK_INT >= 29 -> arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.ACCESS_MEDIA_LOCATION
            )
            else -> arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
        val activity = findHostActivity(context)
        val primaryPerm = permissions.first()
        val permanentlyDenied = mediaRequestedOnce && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, primaryPerm)
        if (permanentlyDenied) {
            permissionSequenceActive = false
            openAppDetailsSettings(context)
        } else {
            mediaPermissionLauncher.launch(permissions)
        }
    }

    fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val activity = findHostActivity(context)
            val permanentlyDenied = notificationRequestedOnce && activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
            if (permanentlyDenied) {
                permissionSequenceActive = false
                openNotificationSettings(context)
            } else {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            if (!areAppNotificationsEnabled(context)) {
                permissionSequenceActive = false
                openNotificationSettings(context)
            } else {
                notificationGranted = true
            }
        }
    }

    fun requestAllFiles() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = try {
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                runCatching { android.util.Log.w("WelcomeScreen", "Suppressed exception: ${e.message}", e) }
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            }
            allFilesLauncher.launch(intent)
        } else {
            allFilesGranted = true
        }
    }

    // Continue the permission sequence as soon as each preceding permission
    // result returns. Keeping the sequence in Compose state avoids launching
    // another system dialog before the current activity-result callback settles.
    LaunchedEffect(
        permissionSequenceActive,
        mediaGranted,
        notificationGranted,
        allFilesGranted
    ) {
        if (!permissionSequenceActive) return@LaunchedEffect

        when {
            !mediaGranted -> requestMedia()
            !notificationGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                requestNotifications()
            !allFilesGranted -> requestAllFiles()
            else -> permissionSequenceActive = false
        }
    }

    // Atmospheric mist/fog gradient matching Emre style (#F3F5F7 to #161A20)
    val mistGradient = Brush.verticalGradient(
        0.00f to Color(0xFFF3F5F7),
        0.28f to Color(0xFFE2E7EC),
        0.58f to Color(0xFF8F9BA8),
        0.82f to Color(0xFF38414D),
        1.00f to Color(0xFF161A20)
    )

    val grantedCount = (if (mediaGranted) 1 else 0) +
        (if (notificationGranted) 1 else 0) +
        (if (allFilesGranted) 1 else 0)
    val allPermissionsGranted = grantedCount == 3

    val buttonText = when {
        allPermissionsGranted -> "Enter Emre"
        grantedCount in 1..2 -> "Growing Wings"
        else -> "Liberate Emre"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(mistGradient)
            .testTag("welcome_screen")
    ) {
        // Render the active onboarding step directly. This keeps navigation
        // instantaneous and avoids AnimatedContent API/version differences.
        when (currentStep) {
                0 -> {
                    // Screen 1: Minimalist Emre Splash for First Setup Run
                    // Centered large logo, no corner arrow, and subtle "Tap to continue" at the bottom
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { currentStep = 1 }
                            .testTag("welcome_intro_next_button")
                    ) {
                        // Centered large logo
                        Icon(
                            painter = painterResource(R.drawable.ic_app_logo),
                            contentDescription = "Emre Gallery",
                            modifier = Modifier
                                .size(168.dp)
                                .align(Alignment.Center)
                                .testTag("welcome_intro_logo"),
                            tint = Color(0xFF1D2228)
                        )

                        // Bottom "Tap to continue" in small font size
                        Text(
                            text = stringResource(R.string.welcome_tap_to_continue),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Normal,
                                letterSpacing = 0.3.sp,
                                color = Color.White.copy(alpha = 0.82f)
                            ),
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 42.dp)
                                .testTag("welcome_intro_tap_to_continue")
                        )
                    }
                }
                1 -> {
                    // Screen 2: "Let's Personalize" Welcome Customization Screen
                    PersonalizeStep(
                        onSkip = {
                            currentStep = 2
                        },
                        onSave = { ocrEngine, mlKitLangs, ocrLangs, ppOcrPacks, ocrModel, deepReadModel, faceEngineOption ->
                            coroutineScope.launch {
                                // Persist every engine's selection so switching engines later
                                // does not discard the choices made during onboarding.
                                preferencesRepository.setOcrEngine(ocrEngine)
                                preferencesRepository.setMlKitLanguages(mlKitLangs)
                                preferencesRepository.setOcrLanguages(ocrLangs)
                                preferencesRepository.setPpOcrScriptPacks(ppOcrPacks)
                                preferencesRepository.setOcrModel(ocrModel)
                                DeepReadModelManager.setSelectedModel(context, deepReadModel)

                                // Save Face Recognition configuration
                                when (faceEngineOption) {
                                    "disable" -> {
                                        FaceRecognitionSettings.disableFaceRecognition(context)
                                    }
                                    "yolo" -> {
                                        FaceRecognitionSettings.setFaceRecognitionEnabled(context, true)
                                        FaceRecognitionSettings.setActiveEngine(context, EnteFaceConstants.ENGINE_ID)
                                    }
                                    "buffalo" -> {
                                        FaceRecognitionSettings.setFaceRecognitionEnabled(context, true)
                                        FaceRecognitionSettings.setActiveEngine(context, BuffaloLFaceEngine.ENGINE_ID)
                                    }
                                }
                            }
                            currentStep = 2
                        }
                    )
                }
                2 -> {
                    // Screen 3: "Let's set things up" Permissions screen
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Spacer(Modifier.height(36.dp))

                        // Soft circular halo with Emre logo
                        Surface(
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.50f),
                            modifier = Modifier.size(84.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_app_logo),
                                    contentDescription = null,
                                    modifier = Modifier.size(38.dp),
                                    tint = Color(0xFF161A20)
                                )
                            }
                        }

                        Spacer(Modifier.height(28.dp))

                        // Editorial Serif Headline
                        Text(
                            text = "Let’s set things up",
                            fontFamily = FontFamily.Serif,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Normal,
                            color = Color(0xFF14171B)
                        )

                        Spacer(Modifier.height(32.dp))

                        // Card 1: Photos and videos
                        PermissionCard(
                            icon = Icons.Outlined.Photo,
                            title = "Photos and videos",
                            isGranted = mediaGranted,
                            onClick = { if (!mediaGranted) requestMedia() },
                            testTag = "welcome_permission_media"
                        )

                        Spacer(Modifier.height(14.dp))

                        // Card 2: Notifications
                        PermissionCard(
                            icon = Icons.Outlined.Notifications,
                            title = "Notifications",
                            isGranted = notificationGranted,
                            onClick = { if (!notificationGranted) requestNotifications() },
                            testTag = "welcome_permission_notifications"
                        )

                        Spacer(Modifier.height(14.dp))

                        // Card 3: All files access
                        PermissionCard(
                            icon = Icons.Outlined.FolderCopy,
                            title = "All files access",
                            isGranted = allFilesGranted,
                            onClick = { if (!allFilesGranted) requestAllFiles() },
                            testTag = "welcome_permission_all_files"
                        )

                        Spacer(Modifier.weight(1f))

                        // Dynamic Action Button:
                        // "Liberate Emre" (0 granted) -> "Growing Wings" (1 or 2 granted) -> "Enter Emre" (all 3 granted)
                        // Arrow appears ONLY on "Enter Emre"
                        Button(
                            onClick = {
                                if (allPermissionsGranted) {
                                    onComplete()
                                } else {
                                    permissionSequenceActive = true
                                }
                            },
                            shape = RoundedCornerShape(32.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (allPermissionsGranted) Color.White else Color(0x33485666),
                                contentColor = if (allPermissionsGranted) Color(0xFF14171B) else Color.White
                            ),
                            border = BorderStroke(
                                1.dp,
                                if (allPermissionsGranted) Color.White else Color.White.copy(alpha = 0.25f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .padding(bottom = 4.dp)
                                .testTag("welcome_continue_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = buttonText,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (allPermissionsGranted) Color(0xFF14171B) else Color.White
                                    )
                                )
                                if (allPermissionsGranted) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = Color(0xFF14171B)
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(28.dp))
                    }
                }
        }
    }
}

@Composable
private fun PersonalizeStep(
    onSkip: () -> Unit,
    onSave: (
        ocrEngine: String,
        mlKitLangs: Set<String>,
        ocrLangs: Set<String>,
        ppOcrPacks: Set<String>,
        ocrModel: String,
        deepReadModel: DeepReadModel,
        faceEngineOption: String
    ) -> Unit
) {
    val context = LocalContext.current
    var ocrExpanded by remember { mutableStateOf(false) }
    var faceExpanded by remember { mutableStateOf(false) }
    var aiExpanded by remember { mutableStateOf(false) }

    var selectedOcrEngine by remember { mutableStateOf("mlkit") }
    var selectedTesseractModel by remember { mutableStateOf(TesseractModel.FAST.id) }
    var selectedDeepReadModel by remember { mutableStateOf(DeepReadModelManager.getSelectedModel(context)) }
    var selectedMlKitLanguages by remember { mutableStateOf(setOf("latin")) }
    var selectedOcrLanguages by remember { mutableStateOf(setOf("eng")) }
    var selectedPpOcrScriptPacks by remember { mutableStateOf(PpOcrV5ScriptPack.DEFAULT_SELECTION) }
    var selectedFaceEngineOption by remember { mutableStateOf("disable") } // "disable", "yolo", "buffalo"

    val isAnyExpanded = ocrExpanded || faceExpanded || aiExpanded
    val scrollState = rememberScrollState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("welcome_personalize_step")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .statusBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(28.dp))

            // Soft circular halo with Emre logo
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.50f),
                modifier = Modifier.size(80.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_app_logo),
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                        tint = Color(0xFF161A20)
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            // Editorial Serif Headline
            Text(
                text = "Let’s Personalize",
                fontFamily = FontFamily.Serif,
                fontSize = 32.sp,
                fontWeight = FontWeight.Normal,
                color = Color(0xFF14171B)
            )

            Spacer(Modifier.height(26.dp))

            // Card 1: OCR (Expandable)
            PersonalizeOcrCard(
                isExpanded = ocrExpanded,
                onToggleExpand = {
                    val willExpand = !ocrExpanded
                    ocrExpanded = willExpand
                    if (willExpand) {
                        faceExpanded = false
                        aiExpanded = false
                    }
                },
                selectedEngine = selectedOcrEngine,
                onSelectEngine = { selectedOcrEngine = it },
                selectedTesseractModel = selectedTesseractModel,
                onSelectTesseractModel = { selectedTesseractModel = it },
                selectedDeepReadModel = selectedDeepReadModel,
                onSelectDeepReadModel = { selectedDeepReadModel = it },
                selectedMlKitLangs = selectedMlKitLanguages,
                onToggleMlKitLang = { langCode ->
                    selectedMlKitLanguages = if (langCode in selectedMlKitLanguages) {
                        if (selectedMlKitLanguages.size > 1) selectedMlKitLanguages - langCode else selectedMlKitLanguages
                    } else {
                        selectedMlKitLanguages + langCode
                    }
                },
                selectedOcrLangs = selectedOcrLanguages,
                onToggleOcrLang = { langCode ->
                    selectedOcrLanguages = if (langCode in selectedOcrLanguages) {
                        if (selectedOcrLanguages.size > 1) selectedOcrLanguages - langCode else selectedOcrLanguages
                    } else {
                        selectedOcrLanguages + langCode
                    }
                },
                selectedPpOcrScriptPacks = selectedPpOcrScriptPacks,
                onTogglePpOcrScriptPack = { languageCode ->
                    selectedPpOcrScriptPacks = if (languageCode in selectedPpOcrScriptPacks) {
                        if (selectedPpOcrScriptPacks.size > 1) {
                            selectedPpOcrScriptPacks - languageCode
                        } else {
                            selectedPpOcrScriptPacks
                        }
                    } else {
                        selectedPpOcrScriptPacks + languageCode
                    }
                }
            )

            Spacer(Modifier.height(14.dp))

            // Card 2: Face Recognition (Expandable)
            PersonalizeFaceRecognitionCard(
                isExpanded = faceExpanded,
                onToggleExpand = {
                    val willExpand = !faceExpanded
                    faceExpanded = willExpand
                    if (willExpand) {
                        ocrExpanded = false
                        aiExpanded = false
                    }
                },
                selectedEngineOption = selectedFaceEngineOption,
                onSelectEngineOption = { selectedFaceEngineOption = it }
            )

            Spacer(Modifier.height(14.dp))

            // Card 3: Custom AI API endpoint configuration
            PersonalizeAiConfigCard(
                isExpanded = aiExpanded,
                onToggleExpand = {
                    val willExpand = !aiExpanded
                    aiExpanded = willExpand
                    if (willExpand) {
                        ocrExpanded = false
                        faceExpanded = false
                    }
                }
            )

            // Generous bottom spacer so that scrolled content never gets obscured behind buttons
            Spacer(Modifier.height(116.dp))
        }

        // Pinned Bottom Navigation Buttons with soft gradient scrim
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.32f to Color(0x99161A20),
                        1.0f to Color(0xF2161A20)
                    )
                )
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(top = 16.dp, bottom = 24.dp)
        ) {
            if (isAnyExpanded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Skip Button
                    Button(
                        onClick = onSkip,
                        shape = RoundedCornerShape(32.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0x1F14171B),
                            contentColor = Color.White
                        ),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .testTag("welcome_personalize_skip_button")
                    ) {
                        Text(
                            text = "Skip",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        )
                    }

                    // Save Button
                    Button(
                        onClick = {
                            onSave(
                                selectedOcrEngine,
                                selectedMlKitLanguages,
                                selectedOcrLanguages,
                                selectedPpOcrScriptPacks,
                                selectedTesseractModel,
                                selectedDeepReadModel,
                                selectedFaceEngineOption
                            )
                        },
                        shape = RoundedCornerShape(32.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF14171B)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .testTag("welcome_personalize_save_button")
                    ) {
                        Text(
                            text = "Save",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF14171B)
                            )
                        )
                    }
                }
            } else {
                // Single Skip Button
                Button(
                    onClick = onSkip,
                    shape = RoundedCornerShape(32.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0x1F14171B),
                        contentColor = Color.White
                    ),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("welcome_personalize_skip_button")
                ) {
                    Text(
                        text = "Skip",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonalizeOcrCard(
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    selectedEngine: String,
    onSelectEngine: (String) -> Unit,
    selectedTesseractModel: String,
    onSelectTesseractModel: (String) -> Unit,
    selectedDeepReadModel: DeepReadModel,
    onSelectDeepReadModel: (DeepReadModel) -> Unit,
    selectedMlKitLangs: Set<String>,
    onToggleMlKitLang: (String) -> Unit,
    selectedOcrLangs: Set<String>,
    onToggleOcrLang: (String) -> Unit,
    selectedPpOcrScriptPacks: Set<String>,
    onTogglePpOcrScriptPack: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color(0x75F5F7FA),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("welcome_personalize_ocr_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header Row (Always visible and clickable to expand/collapse)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.60f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        OcrIcon(tint = Color(0xFF181C22))
                    }
                }

                Spacer(Modifier.width(16.dp))

                Text(
                    text = "OCR",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Normal,
                        color = Color(0xFF14171A)
                    ),
                    modifier = Modifier.weight(1f)
                )

                Icon(
                    imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Default.ChevronRight,
                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                    modifier = Modifier.size(22.dp),
                    tint = Color(0xFF38404A)
                )
            }

            // Expanded Content
            if (isExpanded) {
                HorizontalDivider(
                    color = Color(0x1F000000),
                    thickness = 1.dp,
                    modifier = Modifier.padding(horizontal = 18.dp)
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                ) {
                    // Engine Label
                    Text(
                        text = "Engine",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF14171B)
                        )
                    )

                    Spacer(Modifier.height(8.dp))

                    // Engine Segmented Buttons: Deep Read | PP-OCRv5 | ML Kit | Tesseract
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color(0x0F000000),
                        border = BorderStroke(1.dp, Color(0x1F000000)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(3.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .horizontalScroll(rememberScrollState())
                                    .widthIn(min = maxWidth),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                            SegmentButton(
                                text = "Deep Read",
                                isSelected = selectedEngine == DeepReadOcrEngine.ENGINE_ID,
                                onClick = { onSelectEngine(DeepReadOcrEngine.ENGINE_ID) },
                                modifier = Modifier.testTag("welcome_ocr_engine_deep_read")
                            )

                            SegmentButton(
                                text = "PP-OCRv5",
                                isSelected = selectedEngine == PpOcrV5Engine.ENGINE_ID,
                                onClick = { onSelectEngine(PpOcrV5Engine.ENGINE_ID) }
                            )

                            // ML Kit Option
                            SegmentButton(
                                text = "ML Kit",
                                isSelected = selectedEngine == "mlkit",
                                onClick = { onSelectEngine("mlkit") }
                            )

                            // Tesseract Option
                            SegmentButton(
                                text = "Tesseract",
                                isSelected = selectedEngine == "tesseract",
                                onClick = { onSelectEngine("tesseract") }
                            )
                            }
                        }
                    }

                    if (selectedEngine == "tesseract") {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Tesseract Model",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF14171B)
                            )
                        )
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = Color(0x0F000000),
                            border = BorderStroke(1.dp, Color(0x1F000000)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SegmentButton(
                                    text = "Tess-Fast",
                                    isSelected = selectedTesseractModel == TesseractModel.FAST.id,
                                    onClick = { onSelectTesseractModel(TesseractModel.FAST.id) },
                                    modifier = Modifier.weight(1f)
                                )
                                SegmentButton(
                                    text = "Tess-Best",
                                    isSelected = selectedTesseractModel == TesseractModel.BEST.id,
                                    onClick = { onSelectTesseractModel(TesseractModel.BEST.id) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // Language(s) or Model Label
                    Text(
                        text = if (selectedEngine == DeepReadOcrEngine.ENGINE_ID) "Model" else "Language(s)",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF14171B)
                        )
                    )

                    Spacer(Modifier.height(8.dp))

                    // Language / Model Chips Row (matches Engine segmented pill row colors & track)
                    if (selectedEngine == DeepReadOcrEngine.ENGINE_ID) {
                        WelcomeSegmentedPillRow(
                            rowModifier = Modifier.testTag("welcome_deep_read_models_row")
                        ) {
                            DeepReadModel.OCR_ONLY_MODELS.forEach { model ->
                                WelcomeOcrOptionPill(
                                    label = model.shortName,
                                    isSelected = selectedDeepReadModel == model,
                                    onClick = { onSelectDeepReadModel(model) },
                                    testTag = "welcome_deep_read_model_${model.id}"
                                )
                            }
                        }
                    } else if (selectedEngine == "mlkit") {
                        val mlKitOptions = remember {
                            MlKitLanguage.entries
                                .sortedBy { it.title.lowercase(java.util.Locale.ROOT) }
                                .map { it.code to it.title }
                        }
                        WelcomeSegmentedPillRow(
                            rowModifier = Modifier.testTag("welcome_mlkit_languages_row")
                        ) {
                            mlKitOptions.forEach { (code, label) ->
                                WelcomeOcrOptionPill(
                                    label = label,
                                    isSelected = code in selectedMlKitLangs,
                                    onClick = { onToggleMlKitLang(code) },
                                    testTag = "welcome_mlkit_lang_$code"
                                )
                            }
                        }
                    } else if (selectedEngine == "tesseract") {
                        val tesseractOptions = remember {
                            TesseractOcr.supportedLanguages.entries
                                .sortedBy { it.key.lowercase(java.util.Locale.ROOT) }
                                .map { it.value to it.key }
                        }
                        WelcomeSegmentedPillRow(
                            rowModifier = Modifier.testTag("welcome_tesseract_languages_row")
                        ) {
                            tesseractOptions.forEach { (code, label) ->
                                WelcomeOcrOptionPill(
                                    label = label,
                                    isSelected = code in selectedOcrLangs,
                                    onClick = { onToggleOcrLang(code) },
                                    testTag = "welcome_ocr_lang_$code"
                                )
                            }
                        }
                    } else {
                        val ppOcrOptions = remember {
                            PpOcrV5ScriptPack.entries
                                .sortedBy { it.title.lowercase(java.util.Locale.ROOT) }
                        }
                        WelcomeSegmentedPillRow(
                            rowModifier = Modifier.testTag("welcome_ppocr_languages_row")
                        ) {
                            ppOcrOptions.forEach { pack ->
                                WelcomeOcrOptionPill(
                                    label = pack.title,
                                    isSelected = pack.code in selectedPpOcrScriptPacks,
                                    onClick = { onTogglePpOcrScriptPack(pack.code) },
                                    testTag = "welcome_ppocr_lang_${pack.code}"
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun PersonalizeFaceRecognitionCard(
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    selectedEngineOption: String,
    onSelectEngineOption: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color(0x75F5F7FA),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("welcome_personalize_face_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header Row (Clickable to expand/collapse)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.60f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        FaceRecognitionIcon(tint = Color(0xFF181C22))
                    }
                }

                Spacer(Modifier.width(16.dp))

                Text(
                    text = "Face Recognition",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Normal,
                        color = Color(0xFF14171A)
                    ),
                    modifier = Modifier.weight(1f)
                )

                Icon(
                    imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Default.ChevronRight,
                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                    modifier = Modifier.size(22.dp),
                    tint = Color(0xFF38404A)
                )
            }

            // Expanded Content
            if (isExpanded) {
                HorizontalDivider(
                    color = Color(0x1F000000),
                    thickness = 1.dp,
                    modifier = Modifier.padding(horizontal = 18.dp)
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                ) {
                    // Engine Label
                    Text(
                        text = "Engine",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF14171B)
                        )
                    )

                    Spacer(Modifier.height(8.dp))

                    // Engine Segmented Buttons: Yolo V5 | Buffalo L
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color(0x0F000000),
                        border = BorderStroke(1.dp, Color(0x1F000000)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SegmentButton(
                                text = "Yolo V5",
                                isSelected = selectedEngineOption == "yolo",
                                onClick = { onSelectEngineOption("yolo") },
                                modifier = Modifier.weight(1f)
                            )

                            SegmentButton(
                                text = "Buffalo L",
                                isSelected = selectedEngineOption == "buffalo",
                                onClick = { onSelectEngineOption("buffalo") },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun PersonalizeAiConfigCard(
    isExpanded: Boolean,
    onToggleExpand: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val preferences = remember { PreferencesRepository.getInstance(context.applicationContext) }
    val aiClient = remember { CustomAiClient() }

    var providerName by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var modelId by remember { mutableStateOf("") }
    var protocolOverride by remember { mutableStateOf("auto") }
    var customHeadersJson by remember { mutableStateOf("") }
    var showAdvancedOptions by remember { mutableStateOf(false) }
    var availableModels by remember { mutableStateOf(emptyList<String>()) }
    var isFetchingModels by remember { mutableStateOf(false) }
    var isModelMenuExpanded by remember { mutableStateOf(false) }
    var isTestingEndpoint by remember { mutableStateOf(false) }
    var isSavingEndpoint by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var endpointError by remember { mutableStateOf<String?>(null) }
    var endpointFeedback by remember { mutableStateOf<String?>(null) }
    var capabilityReport by remember {
        mutableStateOf<com.amresalehin.emregallery.ai.EndpointCapabilityReport?>(null)
    }
    var testedEndpointSignature by remember { mutableStateOf<String?>(null) }
    var savedProviderId by remember { mutableStateOf<String?>(null) }

    val endpointSignature = baseUrl.trim().trimEnd('/') + "|" + apiKey.trim() + "|" + modelId.trim() + "|" + protocolOverride.trim() + "|" + customHeadersJson.trim()
    val isOllama = isOllamaEndpoint(baseUrl) || protocolOverride.equals("ollama", ignoreCase = true)
    val canTest = providerName.isNotBlank() &&
        baseUrl.isNotBlank() &&
        (apiKey.isNotBlank() || isOllama) &&
        modelId.isNotBlank() &&
        !isTestingEndpoint &&
        !isSavingEndpoint
    val canSave = testedEndpointSignature == endpointSignature &&
        (capabilityReport?.fullyReady == true || capabilityReport?.text?.supported == true) &&
        !isTestingEndpoint &&
        !isSavingEndpoint

    fun clearEndpointValidation() {
        capabilityReport = null
        testedEndpointSignature = null
        endpointError = null
        endpointFeedback = null
    }

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color(0x75F5F7FA),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("welcome_personalize_ai_config_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.60f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AiConfigurationIcon(tint = Color(0xFF181C22))
                    }
                }

                Spacer(Modifier.width(16.dp))

                Text(
                    text = "AI Configuration",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Normal,
                        color = Color(0xFF14171A)
                    ),
                    modifier = Modifier.weight(1f)
                )

                Icon(
                    imageVector = if (isExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Default.ChevronRight,
                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                    modifier = Modifier.size(22.dp),
                    tint = Color(0xFF38404A)
                )
            }

            if (isExpanded) {
                HorizontalDivider(
                    color = Color(0x1F000000),
                    thickness = 1.dp,
                    modifier = Modifier.padding(horizontal = 18.dp)
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Custom API Endpoint",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF14171B)
                        )
                    )

                    OutlinedTextField(
                        value = providerName,
                        onValueChange = {
                            providerName = it
                            endpointFeedback = null
                        },
                        label = { Text("Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("welcome_ai_provider_name_input")
                    )

                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = {
                            baseUrl = it
                            availableModels = emptyList()
                            isModelMenuExpanded = false
                            fetchError = null
                            clearEndpointValidation()
                        },
                        label = { Text("Base URL") },
                        placeholder = { Text("https://your-provider.example/v1") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("welcome_ai_base_url_input")
                    )

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = {
                            apiKey = it
                            availableModels = emptyList()
                            isModelMenuExpanded = false
                            fetchError = null
                            clearEndpointValidation()
                        },
                        label = { Text("API Key") },
                        placeholder = { Text(if (isOllama) "Optional for Ollama" else "Enter API key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("welcome_ai_api_key_input")
                    )

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = modelId,
                            onValueChange = {
                                modelId = it
                                clearEndpointValidation()
                            },
                            label = { Text("Model") },
                            placeholder = { Text("Enter or fetch model") },
                            singleLine = true,
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            if (baseUrl.isBlank() || (!isOllama && apiKey.isBlank())) {
                                                fetchError = "Enter a Base URL and API key before fetching models."
                                                return@IconButton
                                            }
                                            isFetchingModels = true
                                            availableModels = emptyList()
                                            isModelMenuExpanded = false
                                            fetchError = null
                                            scope.launch {
                                                try {
                                                    aiClient.fetchAvailableModels(
                                                        AiConfig(
                                                            baseUrl = baseUrl.trim().trimEnd('/'),
                                                            apiKey = apiKey.trim(),
                                                            protocolOverride = protocolOverride,
                                                            customHeadersJson = customHeadersJson.trim()
                                                        )
                                                    ).onSuccess { models ->
                                                        availableModels = models
                                                        if (models.isEmpty()) {
                                                            fetchError = "The endpoint returned no models."
                                                        } else {
                                                            isModelMenuExpanded = true
                                                        }
                                                    }.onFailure { error ->
                                                        fetchError = error.message ?: "Could not fetch models."
                                                    }
                                                } finally {
                                                    isFetchingModels = false
                                                }
                                            }
                                        },
                                        enabled = !isFetchingModels && baseUrl.isNotBlank() &&
                                            (apiKey.isNotBlank() || isOllama),
                                        modifier = Modifier.testTag("welcome_ai_fetch_models_button")
                                    ) {
                                        if (isFetchingModels) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Text("Fetch", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                    IconButton(
                                        onClick = { isModelMenuExpanded = !isModelMenuExpanded },
                                        enabled = !isFetchingModels && availableModels.isNotEmpty(),
                                        modifier = Modifier.testTag("welcome_ai_model_dropdown_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = "Show available models"
                                        )
                                    }
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("welcome_ai_model_input")
                        )

                        DropdownMenu(
                            expanded = isModelMenuExpanded && !isFetchingModels && availableModels.isNotEmpty(),
                            onDismissRequest = { isModelMenuExpanded = false },
                            modifier = Modifier
                                .width(maxWidth)
                                .heightIn(max = 320.dp)
                        ) {
                            availableModels.forEach { model ->
                                DropdownMenuItem(
                                    text = { Text(model, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                                    onClick = {
                                        modelId = model
                                        isModelMenuExpanded = false
                                        clearEndpointValidation()
                                    }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAdvancedOptions = !showAdvancedOptions }
                            .padding(vertical = 2.dp)
                            .testTag("welcome_ai_advanced_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Advanced (Protocol & Custom Headers)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF38404A)
                        )
                        Icon(
                            imageVector = if (showAdvancedOptions) Icons.Outlined.KeyboardArrowUp else Icons.Default.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = Color(0xFF38404A)
                        )
                    }

                    if (showAdvancedOptions) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("auto" to "Auto", "openai" to "OpenAI", "anthropic" to "Anthropic", "gemini" to "Gemini", "ollama" to "Ollama").forEach { (key, label) ->
                                val selected = protocolOverride.equals(key, ignoreCase = true)
                                Surface(
                                    onClick = {
                                        protocolOverride = key
                                        clearEndpointValidation()
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) Color(0xFF14171A) else Color.White.copy(alpha = 0.7f),
                                    border = BorderStroke(1.dp, Color(0x26000000)),
                                    modifier = Modifier.testTag("welcome_ai_protocol_$key")
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) Color.White else Color(0xFF14171A),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = customHeadersJson,
                            onValueChange = {
                                customHeadersJson = it
                                clearEndpointValidation()
                            },
                            label = { Text("Custom HTTP Headers (JSON, optional)") },
                            placeholder = { Text("{\"HTTP-Referer\":\"https://app.local\"}") },
                            singleLine = false,
                            minLines = 2,
                            maxLines = 4,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("welcome_ai_custom_headers_input")
                        )
                    }

                    fetchError?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFB3261E)
                        )
                    }

                    endpointError?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFB3261E)
                        )
                    }

                    capabilityReport?.let { report ->
                        Text(
                            text = "Text: " + (if (report.text.supported) "Supported" else "Not supported") +
                                "  ·  Vision: " + (if (report.vision.supported) "Supported" else "Not supported"),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (report.fullyReady) Color(0xFF237A45) else Color(0xFFB26A00)
                        )
                    }

                    endpointFeedback?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF237A45)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (!canTest) return@OutlinedButton
                                isTestingEndpoint = true
                                clearEndpointValidation()
                                scope.launch {
                                    try {
                                        aiClient.testEndpointCapabilities(
                                            AiConfig(
                                                baseUrl = baseUrl.trim().trimEnd('/'),
                                                apiKey = apiKey.trim(),
                                                modelId = modelId.trim(),
                                                protocolOverride = protocolOverride,
                                                customHeadersJson = customHeadersJson.trim()
                                            )
                                        ).onSuccess { report ->
                                            capabilityReport = report
                                            if (report.fullyReady || report.text.supported) {
                                                testedEndpointSignature = endpointSignature
                                                if (!report.vision.supported) {
                                                    endpointFeedback = "Text supported (vision unsupported — ready for Ask Emre, Bookmarks & OCR)."
                                                }
                                            } else {
                                                endpointError = "The endpoint must support at least text requests."
                                            }
                                        }.onFailure { error ->
                                            endpointError = error.message ?: "Endpoint test failed."
                                        }
                                    } finally {
                                        isTestingEndpoint = false
                                    }
                                }
                            },
                            enabled = canTest,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("welcome_ai_test_endpoint_button")
                        ) {
                            Text(if (isTestingEndpoint) "Testing…" else "Test")
                        }

                        Button(
                            onClick = {
                                if (!canSave) return@Button
                                isSavingEndpoint = true
                                endpointError = null
                                endpointFeedback = null
                                scope.launch {
                                    try {
                                        val savedId = preferences.saveAiProviderConfig(
                                            providerId = savedProviderId ?: "__welcome_custom_api__",
                                            name = providerName.trim(),
                                            baseUrl = baseUrl.trim().trimEnd('/'),
                                            apiKey = apiKey.trim(),
                                            modelId = modelId.trim(),
                                            protocolOverride = protocolOverride,
                                            customHeadersJson = customHeadersJson.trim()
                                        )
                                        preferences.selectAiProvider(savedId)
                                        preferences.setAiEnabled(true)
                                        savedProviderId = savedId
                                        endpointFeedback = "Saved and selected as the active AI provider."
                                    } catch (error: Exception) {
                                        endpointError = error.message ?: "Could not save AI provider."
                                    } finally {
                                        isSavingEndpoint = false
                                    }
                                }
                            },
                            enabled = canSave && providerName.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .testTag("welcome_ai_save_endpoint_button")
                        ) {
                            Text(if (isSavingEndpoint) "Saving…" else "Save")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomeSegmentedPillRow(
    rowModifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color(0x0F000000),
        border = BorderStroke(1.dp, Color(0x1F000000)),
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp)
        ) {
            Row(
                modifier = rowModifier
                    .fillMaxHeight()
                    .horizontalScroll(rememberScrollState())
                    .widthIn(min = maxWidth),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

@Composable
private fun WelcomeOcrOptionPill(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (isSelected) Color(0xFF161A20) else Color.Transparent,
        modifier = Modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) Color.White else Color(0xFF14171B)
                )
            )
        }
    }
}

@Composable
private fun SegmentButton(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (isSelected) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF161A20),
            modifier = modifier.fillMaxHeight()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxHeight()
                    .padding(horizontal = 12.dp)
            ) {
                Text(
                    text = text,
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                )
            }
        }
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .fillMaxHeight()
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = text,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color(0xFF14171B)
                )
            )
        }
    }
}

@Composable
private fun OcrIcon(modifier: Modifier = Modifier, tint: Color = Color(0xFF181C22)) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.8.dp.toPx()
            val w = size.width
            val h = size.height

            // Top-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, cornerLength), strokeWidth)

            // Top-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w, cornerLength), strokeWidth)

            // Bottom-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(0f, h - cornerLength), strokeWidth)

            // Bottom-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w, h - cornerLength), strokeWidth)
        }
        Text(
            text = "OCR",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 7.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.2.sp,
                color = tint
            )
        )
    }
}

@Composable
private fun AiConfigurationIcon(modifier: Modifier = Modifier, tint: Color = Color(0xFF181C22)) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.5.dp.toPx()
            val w = size.width
            val h = size.height

            // Top-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, cornerLength), strokeWidth)

            // Top-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w, cornerLength), strokeWidth)

            // Bottom-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(0f, h - cornerLength), strokeWidth)

            // Bottom-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w, h - cornerLength), strokeWidth)
        }
        Icon(
            imageVector = Icons.Outlined.Settings,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint
        )
    }
}

@Composable
private fun FaceRecognitionIcon(modifier: Modifier = Modifier, tint: Color = Color(0xFF181C22)) {
    Box(
        modifier = modifier.size(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 1.6.dp.toPx()
            val cornerLength = 4.5.dp.toPx()
            val w = size.width
            val h = size.height

            // Top-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(0f, cornerLength), strokeWidth)

            // Top-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w - cornerLength, 0f), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, 0f), androidx.compose.ui.geometry.Offset(w, cornerLength), strokeWidth)

            // Bottom-left
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(0f, h), androidx.compose.ui.geometry.Offset(0f, h - cornerLength), strokeWidth)

            // Bottom-right
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w - cornerLength, h), strokeWidth)
            drawLine(tint, androidx.compose.ui.geometry.Offset(w, h), androidx.compose.ui.geometry.Offset(w, h - cornerLength), strokeWidth)
        }
        Icon(
            imageVector = Icons.Outlined.Face,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint
        )
    }
}

@Composable
private fun PermissionCard(
    icon: ImageVector,
    title: String,
    isGranted: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color(0x75F5F7FA),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.60f),
                modifier = Modifier.size(46.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = Color(0xFF181C22)
                    )
                }
            }

            Spacer(Modifier.width(16.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color(0xFF14171A)
                ),
                modifier = Modifier.weight(1f)
            )

            if (isGranted) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "Permission granted",
                    modifier = Modifier.size(22.dp),
                    tint = Color(0xFF14171A)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Grant permission",
                    modifier = Modifier.size(22.dp),
                    tint = Color(0xFF38404A)
                )
            }
        }
    }
}
