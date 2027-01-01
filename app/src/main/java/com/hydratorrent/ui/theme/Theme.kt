package com.hydratorrent.ui.theme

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

private val RoyalPlumDarkColorScheme = darkColorScheme(
    primary = HydraPrimary,
    onPrimary = HydraDarkBackground,
    primaryContainer = Color(0xFF633F08),
    onPrimaryContainer = HydraCream,
    secondary = Color(0xFFF0BCD8),
    onSecondary = HydraDarkBackground,
    secondaryContainer = Color(0xFF652950),
    onSecondaryContainer = HydraCream,
    tertiary = HydraSuccess,
    onTertiary = HydraDarkBackground,
    tertiaryContainer = Color(0xFF563C1D),
    onTertiaryContainer = HydraSuccess,
    background = HydraDarkBackground,
    onBackground = HydraLightBackground,
    surface = HydraDarkSurface,
    onSurface = HydraLightBackground,
    surfaceVariant = HydraDarkCard,
    onSurfaceVariant = Color(0xFFDDBFD0),
    surfaceContainerLowest = HydraDarkBackground,
    surfaceContainerLow = Color(0xFF3A0D2D),
    surfaceContainer = HydraDarkSurface,
    surfaceContainerHigh = HydraDarkCard,
    surfaceContainerHighest = HydraDarkCardElevated,
    outline = HydraDarkBorder,
    outlineVariant = HydraDarkBorderBright,
    inverseSurface = HydraLightBackground,
    inverseOnSurface = HydraDarkBackground,
    inversePrimary = HydraPrimaryDark,
    error = HydraError,
    onError = Color(0xFF471010)
)

private val AmoledDarkColorScheme = RoyalPlumDarkColorScheme.copy(
    background = HydraAmoledBackground,
    surface = HydraAmoledSurface,
    surfaceVariant = HydraAmoledCard,
    surfaceContainerLowest = HydraAmoledBackground,
    surfaceContainerLow = Color(0xFF0A0509),
    surfaceContainer = HydraAmoledSurface,
    surfaceContainerHigh = HydraAmoledCard,
    surfaceContainerHighest = Color(0xFF34162B),
    outline = HydraAmoledBorder
)

private val IvoryLightColorScheme = lightColorScheme(
    primary = HydraPrimaryDark,
    onPrimary = Color.White,
    primaryContainer = HydraPrimaryLightContainer,
    onPrimaryContainer = HydraDarkBackground,
    secondary = Color(0xFF71435F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1D9E9),
    onSecondaryContainer = Color(0xFF401334),
    tertiary = HydraSuccessDark,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFEAC6),
    onTertiaryContainer = Color(0xFF482504),
    background = HydraLightBackground,
    onBackground = HydraDarkBackground,
    surface = HydraLightSurface,
    onSurface = HydraDarkBackground,
    surfaceVariant = HydraLightCard,
    onSurfaceVariant = Color(0xFF684B59),
    surfaceContainerLowest = HydraLightSurface,
    surfaceContainerLow = HydraLightBackground,
    surfaceContainer = HydraLightCard,
    surfaceContainerHigh = Color(0xFFF0DECF),
    surfaceContainerHighest = HydraLightTrack,
    outline = HydraLightBorder,
    outlineVariant = Color(0xFFAE849B),
    inverseSurface = HydraDarkBackground,
    inverseOnSurface = HydraLightBackground,
    inversePrimary = HydraPrimary,
    error = HydraErrorDark,
    onError = Color.White
)

@Composable
fun HydraTorrentTheme(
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
                base.copy(background = Color.Black, surface = HydraAmoledSurface, surfaceContainerLowest = Color.Black)
            } else {
                base
            }
        }
        darkTheme && amoledBlack -> AmoledDarkColorScheme
        darkTheme -> RoyalPlumDarkColorScheme
        else -> IvoryLightColorScheme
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
        typography = HydraTypography,
        content = content
    )
}
