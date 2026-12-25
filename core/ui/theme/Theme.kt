package com.amresalehin.emregallery.core.ui.theme

import android.graphics.drawable.ColorDrawable
import android.view.Window
import androidx.core.view.WindowCompat
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

// Emre Gallery is strictly monochrome. Palette built from pure neutrals:
// whites, grays, and near-blacks carry the entire interface. Color is not decoration.
private val Light = lightColorScheme(
    primary = Color(0xFF202020),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE8E8E8),
    onPrimaryContainer = Color(0xFF141414),
    secondary = Color(0xFF555555),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEEEEEE),
    onSecondaryContainer = Color(0xFF222222),
    tertiary = Color(0xFF383838),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE2E2E2),
    onTertiaryContainer = Color(0xFF141414),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF141414),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF141414),
    surfaceVariant = Color(0xFFE8E8E8),
    onSurfaceVariant = Color(0xFF444444),
    surfaceTint = Color(0x00000000),
    surfaceDim = Color(0xFFDCDCDC),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F6F6),
    surfaceContainer = Color(0xFFF0F0F0),
    surfaceContainerHigh = Color(0xFFE9E9E9),
    surfaceContainerHighest = Color(0xFFE2E2E2),
    inverseSurface = Color(0xFF282828),
    inverseOnSurface = Color(0xFFF5F5F5),
    inversePrimary = Color(0xFFD4D4D4),
    outline = Color(0xFF757575),
    outlineVariant = Color(0xFFD0D0D0),
    scrim = Color(0x99000000)
)

private val Dark = darkColorScheme(
    primary = Color(0xFFEEEEEE),
    onPrimary = Color(0xFF161616),
    primaryContainer = Color(0xFF303030),
    onPrimaryContainer = Color(0xFFF4F4F4),
    secondary = Color(0xFFBBBBBB),
    onSecondary = Color(0xFF1C1C1C),
    secondaryContainer = Color(0xFF2C2C2C),
    onSecondaryContainer = Color(0xFFEAEAEA),
    tertiary = Color(0xFFD4D4D4),
    onTertiary = Color(0xFF1A1A1A),
    tertiaryContainer = Color(0xFF2E2E2E),
    onTertiaryContainer = Color(0xFFEEEEEE),
    background = Color(0xFF101010),
    onBackground = Color(0xFFEDEDED),
    surface = Color(0xFF101010),
    onSurface = Color(0xFFEDEDED),
    surfaceVariant = Color(0xFF262626),
    onSurfaceVariant = Color(0xFFC0C0C0),
    surfaceTint = Color(0x00000000),
    surfaceDim = Color(0xFF0C0C0C),
    surfaceBright = Color(0xFF343434),
    surfaceContainerLowest = Color(0xFF0B0B0B),
    surfaceContainerLow = Color(0xFF171717),
    surfaceContainer = Color(0xFF1E1E1E),
    surfaceContainerHigh = Color(0xFF262626),
    surfaceContainerHighest = Color(0xFF2F2F2F),
    inverseSurface = Color(0xFFEDEDED),
    inverseOnSurface = Color(0xFF222222),
    inversePrimary = Color(0xFF404040),
    outline = Color(0xFF808080),
    outlineVariant = Color(0xFF404040),
    scrim = Color(0x99000000)
)

/** Resolved dark-theme state for the active Emre Gallery palette (respects light/dark/system setting). */
val LocalEmreGalleryDarkTheme = staticCompositionLocalOf { false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EmreGalleryTheme(
    theme: String = "system",
    surfaceColor: Color? = null,
    window: Window? = null,
    content: @Composable () -> Unit
) {
    val darkTheme = resolveEmreGalleryDarkTheme(theme, isSystemInDarkTheme())
    val colors = if (darkTheme) Dark else Light

    // Compose and Activity startup share this exact window-theme implementation.
    // There is only one palette resolver and one set of system-bar rules.
    DisposableEffect(window, darkTheme) {
        window?.let { applyEmreGalleryWindowTheme(it, darkTheme) }
        onDispose { }
    }

    MaterialTheme(colorScheme = colors) {
        // A null ripple configuration disables Material 3's ripple/press indication
        // throughout the app while preserving click, long-press, and gesture behavior.
        CompositionLocalProvider(
            LocalRippleConfiguration provides null,
            LocalEmreGalleryDarkTheme provides darkTheme
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = surfaceColor ?: colors.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
                content = content
            )
        }
    }
}

/** Resolves the selected app theme using the device theme only for the System option. */
fun resolveEmreGalleryDarkTheme(theme: String, systemDark: Boolean): Boolean = when (theme) {
    "dark" -> true
    "light" -> false
    else -> systemDark
}

/** Applies the selected palette to the Activity window before content is drawn. */
fun applyEmreGalleryWindowTheme(window: Window, darkTheme: Boolean) {
    val colors = if (darkTheme) Dark else Light
    window.setBackgroundDrawable(ColorDrawable(colors.background.toArgb()))
    window.statusBarColor = android.graphics.Color.TRANSPARENT
    window.navigationBarColor = android.graphics.Color.TRANSPARENT
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
    }
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = !darkTheme
        isAppearanceLightNavigationBars = !darkTheme
    }
}
