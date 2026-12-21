package com.nutorrent.ui.theme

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val ObsidianDarkColorScheme = darkColorScheme(
    primary = NuPrimary,
    onPrimary = Color(0xFF00141C),
    primaryContainer = NuDarkContainer,
    onPrimaryContainer = NuPrimary,
    secondary = NuElectricPurple,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF132638),
    onSecondaryContainer = Color(0xFFBCE6F7),
    tertiary = NuSuccess,
    onTertiary = Color(0xFF002114),
    tertiaryContainer = Color(0xFF0B2E22),
    onTertiaryContainer = NuSuccess,
    background = NuDarkBackground,
    onBackground = Color(0xFFF1F5F9),
    surface = NuDarkSurface,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = NuDarkCard,
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerLowest = NuDarkBackground,
    surfaceContainerLow = Color(0xFF090E16),
    surfaceContainer = NuDarkSurface,
    surfaceContainerHigh = NuDarkCard,
    surfaceContainerHighest = NuDarkCardElevated,
    outline = NuDarkBorder,
    outlineVariant = NuDarkBorderBright,
    error = NuError,
    onError = Color.White
)

private val AmoledDarkColorScheme = ObsidianDarkColorScheme.copy(
    background = NuAmoledBackground,
    surface = NuAmoledSurface,
    surfaceVariant = NuAmoledCard,
    surfaceContainerLowest = NuAmoledBackground,
    surfaceContainerLow = Color(0xFF04060A),
    surfaceContainer = NuAmoledSurface,
    surfaceContainerHigh = NuAmoledCard,
    surfaceContainerHighest = Color(0xFF141C29),
    outline = NuAmoledBorder
)

private val PorcelainLightColorScheme = lightColorScheme(
    primary = NuPrimaryDark,
    onPrimary = Color.White,
    primaryContainer = NuPrimaryLightContainer,
    onPrimaryContainer = Color(0xFF003B52),
    secondary = NuPrimaryDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEEF5),
    onSecondaryContainer = Color(0xFF0A394A),
    tertiary = NuSuccessDark,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF064E3B),
    background = NuLightBackground,
    onBackground = Color(0xFF0B1220),
    surface = NuLightSurface,
    onSurface = Color(0xFF0B1220),
    surfaceVariant = NuLightCard,
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = NuLightSurface,
    surfaceContainerLow = NuLightBackground,
    surfaceContainer = NuLightCard,
    surfaceContainerHigh = Color(0xFFE4EBF3),
    surfaceContainerHighest = NuLightTrack,
    outline = NuLightBorder,
    outlineVariant = Color(0xFF94A3B8),
    error = NuErrorDark,
    onError = Color.White
)

@Composable
fun NuTorrentTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    amoledBlack: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val base = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (darkTheme && amoledBlack) {
                base.copy(background = Color.Black, surface = Color(0xFF08080A), surfaceContainerLowest = Color.Black)
            } else {
                base
            }
        }
        darkTheme && amoledBlack -> AmoledDarkColorScheme
        darkTheme -> ObsidianDarkColorScheme
        else -> PorcelainLightColorScheme
    }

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
