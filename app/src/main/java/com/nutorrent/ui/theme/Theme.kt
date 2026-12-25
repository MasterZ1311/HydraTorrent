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

private val HydraCarbonDarkColorScheme = darkColorScheme(
    primary = Color(0xFFF8FAFC),
    onPrimary = NuDarkBackground,
    primaryContainer = Color(0xFF1A2220),
    onPrimaryContainer = Color(0xFFF8FAFC),
    secondary = NuPrimary,
    onSecondary = Color(0xFF041A12),
    secondaryContainer = Color(0xFF0C261D),
    onSecondaryContainer = NuNeonPlasma,
    tertiary = NuSuccess,
    onTertiary = Color(0xFF041A12),
    tertiaryContainer = Color(0xFF0B291E),
    onTertiaryContainer = NuSuccess,
    background = NuDarkBackground,
    onBackground = Color(0xFFF4F4F5),
    surface = NuDarkSurface,
    onSurface = Color(0xFFF4F4F5),
    surfaceVariant = NuDarkCard,
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = NuDarkBackground,
    surfaceContainerLow = Color(0xFF0B0D10),
    surfaceContainer = NuDarkSurface,
    surfaceContainerHigh = NuDarkCard,
    surfaceContainerHighest = NuDarkCardElevated,
    outline = NuDarkBorder,
    outlineVariant = NuDarkBorderBright,
    error = NuError,
    onError = Color.White
)

private val AmoledDarkColorScheme = HydraCarbonDarkColorScheme.copy(
    background = NuAmoledBackground,
    surface = NuAmoledSurface,
    surfaceVariant = NuAmoledCard,
    surfaceContainerLowest = NuAmoledBackground,
    surfaceContainerLow = Color(0xFF050608),
    surfaceContainer = NuAmoledSurface,
    surfaceContainerHigh = NuAmoledCard,
    surfaceContainerHighest = Color(0xFF181C23),
    outline = NuAmoledBorder
)

private val HydraAlabasterLightColorScheme = lightColorScheme(
    primary = Color(0xFF0B0D10),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E7EC),
    onPrimaryContainer = Color(0xFF0B0D10),
    secondary = NuPrimaryDark,
    onSecondary = Color.White,
    secondaryContainer = NuPrimaryLightContainer,
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = NuSuccessDark,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF064E3B),
    background = NuLightBackground,
    onBackground = Color(0xFF0B0D10),
    surface = NuLightSurface,
    onSurface = Color(0xFF0B0D10),
    surfaceVariant = NuLightCard,
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainerLowest = NuLightSurface,
    surfaceContainerLow = NuLightBackground,
    surfaceContainer = NuLightCard,
    surfaceContainerHigh = Color(0xFFE6E9EF),
    surfaceContainerHighest = NuLightTrack,
    outline = NuLightBorder,
    outlineVariant = Color(0xFFA1A1AA),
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
                base.copy(background = Color.Black, surface = Color(0xFF08090B), surfaceContainerLowest = Color.Black)
            } else {
                base
            }
        }
        darkTheme && amoledBlack -> AmoledDarkColorScheme
        darkTheme -> HydraCarbonDarkColorScheme
        else -> HydraAlabasterLightColorScheme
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
