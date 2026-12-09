package com.ciotrack.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// ============================================================
// DARK COLOR SCHEME
// ============================================================
private val DarkColorScheme = darkColorScheme(
    // Primary — lighter blue so it pops on dark background
    primary = Color(0xFF90CAF9),
    onPrimary = Color(0xFF0D47A1),
    primaryContainer = Color(0xFF1565C0),
    onPrimaryContainer = Color(0xFFE3F2FD),

    // Secondary — teal/green
    secondary = Color(0xFF80CBC4),
    onSecondary = Color(0xFF004D40),
    secondaryContainer = Color(0xFF00695C),
    onSecondaryContainer = Color(0xFFB2DFDB),

    // Tertiary — orange (used for warning cards)
    tertiary = Color(0xFFFFB74D),
    onTertiary = Color(0xFF4E342E),
    tertiaryContainer = Color(0xFF4E342E),
    onTertiaryContainer = Color(0xFFFFCCBC),

    // Background & surface
    background = Color(0xFF121212),
    onBackground = Color(0xFFE0E0E0),
    surface = Color(0xFF1E1E1E),
    onSurface = Color(0xFFE0E0E0),
    surfaceVariant = Color(0xFF2C2C2C),
    onSurfaceVariant = Color(0xFFBDBDBD),
    surfaceTint = Color(0xFF90CAF9),

    // Outline / borders
    outline = Color(0xFF616161),
    outlineVariant = Color(0xFF424242),

    // Error
    error = Color(0xFFEF9A9A),
    onError = Color(0xFFB71C1C),
    errorContainer = Color(0xFFB71C1C),
    onErrorContainer = Color(0xFFFFCDD2),

    // Inverse
    inverseSurface = Color(0xFFE0E0E0),
    inverseOnSurface = Color(0xFF121212),
    inversePrimary = Color(0xFF1A73E8),

    // Scrim
    scrim = Color(0xFF000000)
)

// ============================================================
// LIGHT COLOR SCHEME
// ============================================================
private val LightColorScheme = lightColorScheme(
    // Primary — CIOTRACK blue
    primary = Color(0xFF1A73E8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),

    // Secondary — green
    secondary = Color(0xFF28A745),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC8E6C9),
    onSecondaryContainer = Color(0xFF1B5E20),

    // Tertiary — orange (used for warning cards)
    tertiary = Color(0xFFFF8F00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFF8E1),
    onTertiaryContainer = Color(0xFFE65100),

    // Background & surface
    background = Color(0xFFF5F7FA),
    onBackground = Color(0xFF212121),
    surface = Color.White,
    onSurface = Color(0xFF212121),
    surfaceVariant = Color(0xFFF0F0F0),
    onSurfaceVariant = Color(0xFF757575),
    surfaceTint = Color(0xFF1A73E8),

    // Outline / borders
    outline = Color(0xFFE0E0E0),
    outlineVariant = Color(0xFFEEEEEE),

    // Error
    error = Color(0xFFDC3545),
    onError = Color.White,
    errorContainer = Color(0xFFFFEBEE),
    onErrorContainer = Color(0xFFC62828),

    // Inverse
    inverseSurface = Color(0xFF212121),
    inverseOnSurface = Color(0xFFF5F7FA),
    inversePrimary = Color(0xFF90CAF9),

    // Scrim
    scrim = Color(0xFF000000)
)

// ============================================================
// THEME COMPOSABLE
// ============================================================
@Composable
fun CIOTRACKTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // ✅ Set to false so your custom colors are used instead of wallpaper-based colors
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window

            @Suppress("DEPRECATION")
            window.statusBarColor = colorScheme.background.toArgb()

            // ✅ Light status bar icons when NOT dark theme; dark icons when light theme
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}