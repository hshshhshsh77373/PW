package dev.sumanth.spd.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.sumanth.spd.utils.HealthResult
import dev.sumanth.spd.utils.HealthStatus

private val OrangeWarn = Color(0xFFFF9800)
private val RedError = Color(0xFFE53935)
private val BlueInfo = Color(0xFF2196F3)
private val GrayMuted = Color(0xFF888888)

private data class BannerStyle(
    val icon: ImageVector,
    val accentColor: Color,
    val bgColor: Color,
    val borderColor: Color
)

@Composable
private fun styleFor(status: HealthStatus): BannerStyle {
    val dark = MaterialTheme.colorScheme.surfaceContainerHigh
    return when (status) {
        HealthStatus.OK -> BannerStyle(
            icon = Icons.Filled.CheckCircle,
            accentColor = MaterialTheme.colorScheme.primary,
            bgColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
            borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
        )
        HealthStatus.YOUTUBE_BOT_DETECTED -> BannerStyle(
            icon = Icons.Filled.Error,
            accentColor = RedError,
            bgColor = RedError.copy(alpha = 0.08f),
            borderColor = RedError.copy(alpha = 0.3f)
        )
        HealthStatus.YOUTUBE_BROKEN -> BannerStyle(
            icon = Icons.Filled.Error,
            accentColor = RedError,
            bgColor = RedError.copy(alpha = 0.08f),
            borderColor = RedError.copy(alpha = 0.3f)
        )
        HealthStatus.NETWORK_ERROR -> BannerStyle(
            icon = Icons.Filled.WifiOff,
            accentColor = GrayMuted,
            bgColor = GrayMuted.copy(alpha = 0.08f),
            borderColor = GrayMuted.copy(alpha = 0.25f)
        )
        HealthStatus.CHECKING -> BannerStyle(
            icon = Icons.Filled.Refresh,
            accentColor = BlueInfo,
            bgColor = BlueInfo.copy(alpha = 0.08f),
            borderColor = BlueInfo.copy(alpha = 0.3f)
        )
        else -> BannerStyle(
            icon = Icons.Filled.Warning,
            accentColor = OrangeWarn,
            bgColor = OrangeWarn.copy(alpha = 0.08f),
            borderColor = OrangeWarn.copy(alpha = 0.3f)
        )
    }
}

@Composable
fun HealthBanner(
    result: HealthResult?,
    isChecking: Boolean,
    onDismiss: () -> Unit,
    onRecheck: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember(result) { mutableStateOf(false) }

    val status = when {
        isChecking -> HealthStatus.CHECKING
        result != null -> result.status
        else -> return
    }

    val shouldShow = status != HealthStatus.OK
    val style = styleFor(status)

    AnimatedVisibility(
        visible = shouldShow || isChecking,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(style.bgColor)
                .border(1.dp, style.borderColor, RoundedCornerShape(16.dp))
                .clickable(enabled = !isChecking) { expanded = !expanded }
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(style.accentColor.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isChecking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = style.accentColor,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = style.icon,
                                contentDescription = null,
                                tint = style.accentColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isChecking) "Checking systems…" else (result?.title ?: ""),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = style.accentColor,
                            fontSize = 13.sp
                        )
                        if (!isChecking && !expanded) {
                            Text(
                                text = "Tap for details",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp
                            )
                        }
                    }

                    if (!isChecking) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "Dismiss",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = expanded && !isChecking) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(10.dp)
                        ) {
                            Text(
                                text = result?.detail ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.End,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            TextButton(onClick = onRecheck) {
                                Icon(
                                    Icons.Filled.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = style.accentColor
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "Check Again",
                                    color = style.accentColor,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
