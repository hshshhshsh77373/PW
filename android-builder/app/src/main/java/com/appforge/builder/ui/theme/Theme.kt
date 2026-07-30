package com.appforge.builder.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AppDarkColors = darkColorScheme(
    primary              = Violet600,
    onPrimary            = Color.White,
    primaryContainer     = Violet700,
    onPrimaryContainer   = Violet300,
    secondary            = Blue500,
    onSecondary          = Color.White,
    secondaryContainer   = Color(0xFF1A2E58),
    onSecondaryContainer = Blue400,
    tertiary             = Emerald500,
    onTertiary           = Color.White,
    tertiaryContainer    = Color(0xFF064E3B),
    onTertiaryContainer  = Emerald400,
    background           = Background,
    onBackground         = OnBackground,
    surface              = Surface,
    onSurface            = OnSurface,
    surfaceVariant       = SurfaceVariant,
    onSurfaceVariant     = OnSurfaceVariant,
    surfaceContainer     = SurfaceContainer,
    outline              = Muted,
    outlineVariant       = SurfaceBright,
    error                = Red500,
    onError              = Color.White,
    errorContainer       = Color(0xFF7F1D1D),
    onErrorContainer     = Red400,
    inverseSurface       = Color(0xFFE2E8F0),
    inverseOnSurface     = Surface,
    inversePrimary       = Violet700,
    scrim                = Color(0xFF000000)
)

@Composable
fun AppForgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppDarkColors,
        typography  = AppTypography,
        content     = content
    )
}
