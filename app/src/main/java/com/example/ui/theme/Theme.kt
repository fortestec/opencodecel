package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = EmeraldPrimary,
    onPrimary = OnEmeraldPrimary,
    primaryContainer = EmeraldContainer,
    onPrimaryContainer = OnEmeraldContainer,
    secondary = CyanSecondary,
    onSecondary = OnCyanSecondary,
    secondaryContainer = CyanContainer,
    onSecondaryContainer = OnCyanContainer,
    tertiary = AmberTertiary,
    onTertiary = OnAmberTertiary,
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = OnAmberContainer,
    error = CoralError,
    onError = OnCoralError,
    errorContainer = CoralContainer,
    onErrorContainer = OnCoralContainer,
    background = Obsidian950,
    onBackground = SlateTextPrimary,
    surface = Obsidian900,
    onSurface = SlateTextPrimary,
    surfaceVariant = Obsidian800,
    onSurfaceVariant = SlateTextSecondary,
    surfaceContainerLowest = Obsidian950,
    surfaceContainerLow = Obsidian900,
    surfaceContainer = Obsidian850,
    surfaceContainerHigh = Obsidian800,
    surfaceContainerHighest = Obsidian700,
    outline = SlateOutline,
    outlineVariant = Obsidian700
)

private val LightColorScheme = lightColorScheme(
    primary = EmeraldLightPrimary,
    onPrimary = PaperSurface,
    primaryContainer = EmeraldLightContainer,
    onPrimaryContainer = OnEmeraldPrimary,
    secondary = CyanLightSecondary,
    onSecondary = PaperSurface,
    secondaryContainer = CyanLightContainer,
    onSecondaryContainer = OnCyanSecondary,
    tertiary = AmberLightTertiary,
    onTertiary = PaperSurface,
    tertiaryContainer = AmberLightContainer,
    onTertiaryContainer = OnAmberTertiary,
    error = CoralError,
    onError = PaperSurface,
    background = PaperBackground,
    onBackground = LightTextPrimary,
    surface = PaperSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = PaperSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    outline = LightOutline
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun OpenCodeRemoteTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
