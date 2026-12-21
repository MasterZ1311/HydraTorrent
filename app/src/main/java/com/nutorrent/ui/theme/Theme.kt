package com.nutorrent.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = NuPrimary,
    onPrimary = Color(0xFF00141C),
    primaryContainer = NuDarkContainer,
    onPrimaryContainer = NuPrimary,
    secondary = NuSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF1A2A3B),
    onSecondaryContainer = Color(0xFFE2E8F0),
    tertiary = NuCyberEmerald,
    onTertiary = Color(0xFF001F14),
    background = NuDarkBackground,
    onBackground = Color(0xFFF1F5F9),
    surface = NuDarkSurface,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = NuDarkCard,
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerLowest = NuDarkBackground,
    surfaceContainerLow = Color(0xFF0C131C),
    surfaceContainer = NuDarkSurface,
    surfaceContainerHigh = NuDarkCard,
    surfaceContainerHighest = Color(0xFF1F2D40),
    outline = NuDarkBorder,
    outlineVariant = Color(0xFF33475F),
    error = NuError,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = NuPrimaryDark,
    onPrimary = Color.White,
    primaryContainer = NuPrimaryLightContainer,
    onPrimaryContainer = Color(0xFF00455E),
    secondary = NuSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2F1F8),
    onSecondaryContainer = Color(0xFF0F172A),
    tertiary = NuSuccessDark,
    onTertiary = Color.White,
    background = NuLightBackground,
    onBackground = Color(0xFF0F172A),
    surface = NuLightSurface,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = NuLightCard,
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = NuLightSurface,
    surfaceContainerLow = NuLightBackground,
    surfaceContainer = NuLightCard,
    surfaceContainerHigh = Color(0xFFE2E8F0),
    surfaceContainerHighest = NuLightTrack,
    outline = NuLightBorder,
    outlineVariant = Color(0xFF94A3B8),
    error = Color(0xFFDC2626),
    onError = Color.White
)

@Composable
fun NuTorrentTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = NuTypography,
        content = content
    )
}
