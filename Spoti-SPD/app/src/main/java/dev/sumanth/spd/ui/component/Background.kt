package dev.sumanth.spd.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import dev.sumanth.spd.ui.theme.AppTheme
import dev.sumanth.spd.ui.theme.ThemeStore
import dev.sumanth.spd.ui.theme.ThemeVisualStyle

@Composable
fun Background(content: @Composable () -> Unit) {
    AppTheme {
        val config by ThemeStore.config.collectAsState()
        val backgroundModifier = when (config.visualStyle) {
            ThemeVisualStyle.GRADIENT -> Modifier.background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    )
                )
            )
            ThemeVisualStyle.GLASS -> Modifier.background(
                Brush.radialGradient(
                    listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = config.glowStrength * 0.45f),
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            ThemeVisualStyle.SOLID -> Modifier.background(MaterialTheme.colorScheme.background)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(backgroundModifier)
        ) {
            content()
        }
    }
}
