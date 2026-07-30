package com.appforge.builder.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.appforge.builder.data.db.BuildStatus
import com.appforge.builder.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*
import kotlin.time.Duration.Companion.milliseconds

// ─── Status Badge ─────────────────────────────────────────────────────────────

@Composable
fun StatusBadge(status: BuildStatus, modifier: Modifier = Modifier) {
    val (label, color, icon) = when (status) {
        BuildStatus.SUCCESS   -> Triple("Success",   Green400,   Icons.Filled.CheckCircle)
        BuildStatus.FAILURE   -> Triple("Failed",    Red400,     Icons.Filled.Cancel)
        BuildStatus.BUILDING  -> Triple("Building",  Blue400,    Icons.Filled.Sync)
        BuildStatus.APPLYING  -> Triple("Applying",  Amber400,   Icons.Filled.Build)
        BuildStatus.PENDING   -> Triple("Pending",   Subtle,     Icons.Outlined.HourglassEmpty)
        BuildStatus.CANCELLED -> Triple("Cancelled", Subtle,     Icons.Filled.Block)
    }
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 1f, targetValue = if (status == BuildStatus.BUILDING || status == BuildStatus.APPLYING) 0.5f else 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "alpha"
    )
    Surface(
        color = color.copy(alpha = 0.15f),
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = color.copy(alpha = alpha), modifier = Modifier.size(12.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Medium)
        }
    }
}

// ─── Job Step Status Icon ─────────────────────────────────────────────────────

@Composable
fun StepStatusIcon(status: String, conclusion: String?) {
    val (icon, color) = when {
        conclusion == "success"            -> Icons.Filled.CheckCircle to Green400
        conclusion == "failure"
                || conclusion == "cancelled" -> Icons.Filled.Cancel to Red400
        status == "in_progress"            -> null to Blue400
        else                               -> Icons.Outlined.RadioButtonUnchecked to Subtle
    }
    if (icon != null) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
    } else {
        // Spinning icon for in_progress
        val infiniteTransition = rememberInfiniteTransition(label = "spin")
        val rotation by infiniteTransition.animateFloat(
            0f, 360f,
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
            label = "rotation"
        )
        Icon(
            Icons.Filled.Sync, contentDescription = null, tint = color,
            modifier = Modifier.size(16.dp).also {
                // Note: actual rotation applied via graphicsLayer in calling site
            }
        )
    }
}

// ─── Elapsed Time ─────────────────────────────────────────────────────────────

@Composable
fun ElapsedTimeText(elapsedMs: Long, modifier: Modifier = Modifier, color: Color = OnSurfaceVariant) {
    val formatted = remember(elapsedMs) {
        val total = elapsedMs / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
    Text(formatted, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier)
}

// ─── Section Header ───────────────────────────────────────────────────────────

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = OnSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        action?.invoke()
    }
}

// ─── Gradient Card ────────────────────────────────────────────────────────────

@Composable
fun GradientCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = SurfaceVariant,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Box(
            modifier = Modifier.background(
                Brush.linearGradient(listOf(
                    Violet600.copy(alpha = 0.12f),
                    Blue600.copy(alpha = 0.08f)
                ))
            )
        ) {
            Column(content = content)
        }
    }
}

// ─── Empty State ──────────────────────────────────────────────────────────────

@Composable
fun EmptyState(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.size(72.dp).clip(CircleShape).background(SurfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Subtle, modifier = Modifier.size(36.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, color = OnSurface, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = OnSurfaceVariant)
    }
}

// ─── Date Format ─────────────────────────────────────────────────────────────

fun Long.toRelativeDate(): String {
    val now = System.currentTimeMillis()
    val diff = now - this
    return when {
        diff < 60_000       -> "just now"
        diff < 3_600_000    -> "${diff / 60_000}m ago"
        diff < 86_400_000   -> "${diff / 3_600_000}h ago"
        diff < 604_800_000  -> "${diff / 86_400_000}d ago"
        else -> SimpleDateFormat("MMM d", Locale.US).format(Date(this))
    }
}

// ─── Log Line Color ───────────────────────────────────────────────────────────

fun logLineColor(type: com.appforge.builder.viewmodel.LogLineType): Color = when (type) {
    com.appforge.builder.viewmodel.LogLineType.ERROR   -> LogError
    com.appforge.builder.viewmodel.LogLineType.WARNING -> LogWarn
    com.appforge.builder.viewmodel.LogLineType.SUCCESS -> LogSuccess
    com.appforge.builder.viewmodel.LogLineType.COMMAND -> LogCommand
    com.appforge.builder.viewmodel.LogLineType.NORMAL  -> LogNormal
}
