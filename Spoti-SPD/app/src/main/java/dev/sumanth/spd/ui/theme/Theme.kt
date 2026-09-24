package dev.sumanth.spd.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val lightScheme = lightColorScheme(
    primary = primaryLight,
    onPrimary = onPrimaryLight,
    primaryContainer = primaryContainerLight,
    onPrimaryContainer = onPrimaryContainerLight,
    secondary = secondaryLight,
    onSecondary = onSecondaryLight,
    secondaryContainer = secondaryContainerLight,
    onSecondaryContainer = onSecondaryContainerLight,
    tertiary = tertiaryLight,
    onTertiary = onTertiaryLight,
    tertiaryContainer = tertiaryContainerLight,
    onTertiaryContainer = onTertiaryContainerLight,
    error = errorLight,
    onError = onErrorLight,
    errorContainer = errorContainerLight,
    onErrorContainer = onErrorContainerLight,
    background = backgroundLight,
    onBackground = onBackgroundLight,
    surface = surfaceLight,
    onSurface = onSurfaceLight,
    surfaceVariant = surfaceVariantLight,
    onSurfaceVariant = onSurfaceVariantLight,
    outline = outlineLight,
    outlineVariant = outlineVariantLight,
    scrim = scrimLight,
    inverseSurface = inverseSurfaceLight,
    inverseOnSurface = inverseOnSurfaceLight,
    inversePrimary = inversePrimaryLight,
    surfaceDim = surfaceDimLight,
    surfaceBright = surfaceBrightLight,
    surfaceContainerLowest = surfaceContainerLowestLight,
    surfaceContainerLow = surfaceContainerLowLight,
    surfaceContainer = surfaceContainerLight,
    surfaceContainerHigh = surfaceContainerHighLight,
    surfaceContainerHighest = surfaceContainerHighestLight,
)

private val darkScheme = darkColorScheme(
    primary = primaryDark,
    onPrimary = onPrimaryDark,
    primaryContainer = primaryContainerDark,
    onPrimaryContainer = onPrimaryContainerDark,
    secondary = secondaryDark,
    onSecondary = onSecondaryDark,
    secondaryContainer = secondaryContainerDark,
    onSecondaryContainer = onSecondaryContainerDark,
    tertiary = tertiaryDark,
    onTertiary = onTertiaryDark,
    tertiaryContainer = tertiaryContainerDark,
    onTertiaryContainer = onTertiaryContainerDark,
    error = errorDark,
    onError = onErrorDark,
    errorContainer = errorContainerDark,
    onErrorContainer = onErrorContainerDark,
    background = backgroundDark,
    onBackground = onBackgroundDark,
    surface = surfaceDark,
    onSurface = onSurfaceDark,
    surfaceVariant = surfaceVariantDark,
    onSurfaceVariant = onSurfaceVariantDark,
    outline = outlineDark,
    outlineVariant = outlineVariantDark,
    scrim = scrimDark,
    inverseSurface = inverseSurfaceDark,
    inverseOnSurface = inverseOnSurfaceDark,
    inversePrimary = inversePrimaryDark,
    surfaceDim = surfaceDimDark,
    surfaceBright = surfaceBrightDark,
    surfaceContainerLowest = surfaceContainerLowestDark,
    surfaceContainerLow = surfaceContainerLowDark,
    surfaceContainer = surfaceContainerDark,
    surfaceContainerHigh = surfaceContainerHighDark,
    surfaceContainerHighest = surfaceContainerHighestDark,
)

@Immutable
data class ColorFamily(
    val color: Color,
    val onColor: Color,
    val colorContainer: Color,
    val onColorContainer: Color
)

val unspecified_scheme = ColorFamily(
    Color.Unspecified, Color.Unspecified, Color.Unspecified, Color.Unspecified
)

@Composable
fun AppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    ThemeStore.initialize(context)
    val storedConfig by ThemeStore.config.collectAsState()
    val config = storedConfig
    val useDarkTheme = when (config.mode) {
        ThemeMode.SYSTEM -> darkTheme
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = when {
        useDarkTheme -> createDarkScheme(config)
        else -> createLightScheme(config)
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = modernShapes(config.cornerRadius),
        typography = modernTypography,
        content = content
    )
}

private fun createLightScheme(config: SpdThemeConfig): androidx.compose.material3.ColorScheme {
    val primaryContainer = blend(config.lightBackground, config.accent, 0.16f)
    val secondaryContainer = blend(config.lightBackground, config.secondaryAccent, 0.16f)
    val tertiaryContainer = blend(config.lightBackground, config.secondaryAccent, 0.12f)
    val onSurface = contrastText(config.lightSurface, config.lightOnSurface)

    return lightColorScheme(
        primary = config.accent,
        onPrimary = contrastOn(config.accent),
        primaryContainer = primaryContainer,
        onPrimaryContainer = contrastText(primaryContainer, config.lightOnSurface),
        secondary = config.secondaryAccent,
        onSecondary = contrastOn(config.secondaryAccent),
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = contrastText(secondaryContainer, config.lightOnSurface),
        tertiary = config.secondaryAccent,
        onTertiary = contrastOn(config.secondaryAccent),
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = contrastText(tertiaryContainer, config.lightOnSurface),
        background = config.lightBackground,
        onBackground = contrastText(config.lightBackground, config.lightOnSurface),
        surface = config.lightBackground,
        onSurface = onSurface,
        surfaceVariant = config.lightSurface,
        onSurfaceVariant = readableVariant(onSurface, config.lightSurface),
        outline = readableOutline(onSurface, config.lightSurface),
        outlineVariant = readableOutlineVariant(onSurface, config.lightSurface),
        surfaceContainerLowest = config.lightBackground,
        surfaceContainerLow = blend(config.lightBackground, config.lightSurface, 0.5f),
        surfaceContainer = config.lightSurface,
        surfaceContainerHigh = config.lightElevated,
        surfaceContainerHighest = config.lightElevated,
        surfaceDim = config.lightSurface,
        surfaceBright = config.lightElevated
    )
}

private fun createDarkScheme(config: SpdThemeConfig): androidx.compose.material3.ColorScheme {
    // Brighten legacy saved configs slightly as well as new presets. This
    // keeps a theme selected before the contrast fix visually consistent with
    // a newly selected preset.
    val highEmphasisText = brightenDarkText(config.darkOnSurface)
    val primaryContainer = blend(config.darkBackground, config.accent, 0.28f)
    val secondaryContainer = blend(config.darkBackground, config.secondaryAccent, 0.24f)
    val tertiaryContainer = blend(config.darkBackground, config.secondaryAccent, 0.2f)
    val onSurface = contrastText(config.darkSurface, highEmphasisText)

    return darkColorScheme(
        primary = config.accent,
        onPrimary = contrastOn(config.accent),
        primaryContainer = primaryContainer,
        onPrimaryContainer = contrastText(primaryContainer, highEmphasisText),
        secondary = config.secondaryAccent,
        onSecondary = contrastOn(config.secondaryAccent),
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = contrastText(secondaryContainer, highEmphasisText),
        tertiary = config.secondaryAccent,
        onTertiary = contrastOn(config.secondaryAccent),
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = contrastText(tertiaryContainer, highEmphasisText),
        background = config.darkBackground,
        onBackground = contrastText(config.darkBackground, highEmphasisText),
        surface = config.darkBackground,
        onSurface = onSurface,
        surfaceVariant = blend(config.darkSurface, highEmphasisText, 0.2f),
        onSurfaceVariant = readableVariant(onSurface, config.darkSurface),
        outline = readableOutline(onSurface, config.darkSurface),
        outlineVariant = readableOutlineVariant(onSurface, config.darkSurface),
        surfaceContainerLowest = config.darkBackground,
        surfaceContainerLow = config.darkSurface,
        surfaceContainer = config.darkSurface,
        surfaceContainerHigh = config.darkElevated,
        surfaceContainerHighest = config.darkElevated,
        surfaceDim = config.darkBackground,
        surfaceBright = config.darkElevated
    )
}

private fun modernShapes(radius: Float) = androidx.compose.material3.Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape((radius * 0.3f).dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape((radius * 0.5f).dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape((radius * 0.7f).dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(radius.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape((radius * 1.35f).dp)
)

private fun contrastOn(color: Color): Color {
    return contrastText(color, Color.White)
}

private fun contrastText(background: Color, preferred: Color): Color {
    val preferredContrast = contrastRatio(background, preferred)
    if (preferredContrast >= 4.5f) return preferred

    return if (contrastRatio(background, Color.Black) >= contrastRatio(background, Color.White)) {
        Color.Black
    } else {
        Color.White
    }
}

private fun contrastRatio(first: Color, second: Color): Float {
    val firstLuminance = first.luminance()
    val secondLuminance = second.luminance()
    val lighter = maxOf(firstLuminance, secondLuminance)
    val darker = minOf(firstLuminance, secondLuminance)
    return (lighter + 0.05f) / (darker + 0.05f)
}

private fun brightenDarkText(color: Color): Color =
    blend(color, Color.White, 0.12f)

/**
 * Keep secondary labels readable without relying on a translucent foreground.
 *
 * The old palette supplied an opaque onSurfaceVariant. Applying alpha here and
 * then applying another alpha at call sites made metadata and subtitles too
 * faint once Theme Studio replaced the fixed palette.
 */
private fun readableVariant(onSurface: Color, background: Color): Color =
    blend(onSurface, background, 0.18f)

private fun readableOutline(onSurface: Color, background: Color): Color =
    blend(onSurface, background, 0.48f)

private fun readableOutlineVariant(onSurface: Color, background: Color): Color =
    blend(onSurface, background, 0.75f)

private fun blend(base: Color, overlay: Color, amount: Float): Color {
    val t = amount.coerceIn(0f, 1f)
    return Color(
        red = base.red + (overlay.red - base.red) * t,
        green = base.green + (overlay.green - base.green) * t,
        blue = base.blue + (overlay.blue - base.blue) * t,
        alpha = 1f
    )
}

private val modernTypography = androidx.compose.material3.Typography(
    displayLarge = androidx.compose.material3.Typography().displayLarge.copy(
        fontSize = 36.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
        letterSpacing = (-1.0).sp
    ),
    displayMedium = androidx.compose.material3.Typography().displayMedium.copy(
        fontSize = 28.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
        letterSpacing = (-0.5).sp
    ),
    displaySmall = androidx.compose.material3.Typography().displaySmall.copy(
        fontSize = 22.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
        letterSpacing = 0.sp
    ),
    headlineLarge = androidx.compose.material3.Typography().headlineLarge.copy(
        fontSize = 20.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
        letterSpacing = 0.sp
    ),
    headlineMedium = androidx.compose.material3.Typography().headlineMedium.copy(
        fontSize = 18.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
        letterSpacing = 0.sp
    ),
    headlineSmall = androidx.compose.material3.Typography().headlineSmall.copy(
        fontSize = 16.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
        letterSpacing = 0.sp
    ),
    titleLarge = androidx.compose.material3.Typography().titleLarge.copy(
        fontSize = 16.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
        letterSpacing = 0.sp
    ),
    titleMedium = androidx.compose.material3.Typography().titleMedium.copy(
        fontSize = 14.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
        letterSpacing = 0.sp
    ),
    titleSmall = androidx.compose.material3.Typography().titleSmall.copy(
        fontSize = 12.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
        letterSpacing = 0.sp
    ),
    bodyLarge = androidx.compose.material3.Typography().bodyLarge.copy(
        fontSize = 16.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        letterSpacing = 0.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = androidx.compose.material3.Typography().bodyMedium.copy(
        fontSize = 14.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        letterSpacing = 0.sp,
        lineHeight = 20.sp
    ),
    bodySmall = androidx.compose.material3.Typography().bodySmall.copy(
        fontSize = 12.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Normal,
        letterSpacing = 0.sp,
        lineHeight = 16.sp
    ),
    labelLarge = androidx.compose.material3.Typography().labelLarge.copy(
        fontSize = 13.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
        letterSpacing = 0.sp
    ),
    labelMedium = androidx.compose.material3.Typography().labelMedium.copy(
        fontSize = 11.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        letterSpacing = 0.2.sp
    ),
    labelSmall = androidx.compose.material3.Typography().labelSmall.copy(
        fontSize = 10.sp,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
        letterSpacing = 0.2.sp
    )
)
