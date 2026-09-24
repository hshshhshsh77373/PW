package dev.sumanth.spd.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context as AndroidContext
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.sumanth.spd.ui.viewmodel.ActiveDownload
import dev.sumanth.spd.ui.viewmodel.YoutubeDownloadViewModel
import dev.sumanth.spd.utils.YtDownloadHistoryEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fmtSpeed(bps: Long): String = when {
    bps <= 0L -> ""
    bps >= 1_048_576L -> "%.1f MB/s".format(bps / 1_048_576.0)
    bps >= 1024L -> "%.0f KB/s".format(bps / 1024.0)
    else -> "$bps B/s"
}

private fun fmtBytes(b: Long): String = when {
    b >= 1_073_741_824L -> "%.1f GB".format(b / 1_073_741_824.0)
    b >= 1_048_576L -> "%.1f MB".format(b / 1_048_576.0)
    b >= 1024L -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

private fun fmtDate(ms: Long): String =
    SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(ms))

@Composable
fun YoutubeDownloadHistoryScreen(
    ytViewModel: YoutubeDownloadViewModel = viewModel(),
    onDismiss: () -> Unit
) {
    val activeDownloads by ytViewModel.activeDownloads.collectAsState()
    val ytHistory by ytViewModel.ytHistory.collectAsState()
    val isPausedAll by ytViewModel.isPausedAll.collectAsState()

    val ongoing = activeDownloads.values.filter { !it.done && !it.failed }
        .sortedByDescending { it.startedAtMs }
    val recentSession = activeDownloads.values.filter { it.done || it.failed }
        .sortedByDescending { it.startedAtMs }

    var showClearConfirm by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0A0A))
        ) {
            Column(modifier = Modifier.fillMaxSize()) {

                // ── TOP BAR ──────────────────────────────────────────────────
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                    MaterialTheme.colorScheme.background
                                )
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onBackground)
                        }
                        Spacer(Modifier.width(4.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Download History",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            val total = ongoing.size + recentSession.size + ytHistory.size
                            Text(
                                buildString {
                                    if (ongoing.isNotEmpty()) {
                                        if (isPausedAll) append("${ongoing.size} paused · ")
                                        else append("${ongoing.size} active · ")
                                    }
                                    append("${ytHistory.size} completed")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.55f)
                            )
                        }
                        if (ytHistory.isNotEmpty()) {
                            IconButton(onClick = { showClearConfirm = true }) {
                                Icon(
                                    Icons.Default.DeleteSweep,
                                    "Clear history",
                                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                                )
                            }
                        }
                    }
                }

                // ── CONTENT ──────────────────────────────────────────────────
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {

                    // ── ACTIVE / ONGOING ─────────────────────────────────────
                    if (ongoing.isNotEmpty()) {
                        item {
                            SectionHeader(
                                icon = {
                                    if (isPausedAll) {
                                        Icon(Icons.Default.Pause, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                    } else {
                                        PulsingDownloadIcon()
                                    }
                                },
                                title = if (isPausedAll) "Downloads Paused" else "Downloading Now",
                                subtitle = "${ongoing.size} in queue",
                                accentColor = MaterialTheme.colorScheme.primary
                            )
                        }
                        itemsIndexed(ongoing) { idx, dl ->
                            AnimatedVisibility(
                                visible = true,
                                enter = fadeIn(tween(300, delayMillis = idx * 60)) +
                                        slideInVertically(tween(300, delayMillis = idx * 60)) { it / 3 }
                            ) {
                                ActiveDownloadCard(
                                    dl = dl,
                                    isPausedAll = isPausedAll,
                                    onCancel = { ytViewModel.cancelDownload(dl.outputPath) },
                                    onPauseAll = { ytViewModel.pauseAllDownloads() },
                                    onResumeAll = { ytViewModel.resumeAllDownloads() }
                                )
                            }
                        }
                        item { Spacer(Modifier.height(8.dp)) }
                    }

                    // ── RECENT (THIS SESSION) ────────────────────────────────
                    if (recentSession.isNotEmpty()) {
                        item {
                            SectionHeader(
                                icon = {
                                    Icon(Icons.Default.Download, null, tint = Color(0xFF4CAF50), modifier = Modifier.size(18.dp))
                                },
                                title = "This Session",
                                subtitle = "${recentSession.size} finished",
                                accentColor = Color(0xFF4CAF50)
                            )
                        }
                        itemsIndexed(recentSession) { idx, dl ->
                            AnimatedVisibility(
                                visible = true,
                                enter = fadeIn(tween(300, delayMillis = idx * 50))
                            ) {
                                SessionDownloadCard(dl, onDelete = {})
                            }
                        }
                        item { Spacer(Modifier.height(8.dp)) }
                    }

                    // ── PERSISTENT HISTORY ───────────────────────────────────
                    if (ytHistory.isNotEmpty()) {
                        item {
                            SectionHeader(
                                icon = {
                                    Icon(Icons.Default.History, null, tint = Color.White.copy(0.6f), modifier = Modifier.size(18.dp))
                                },
                                title = "All History",
                                subtitle = "${ytHistory.size} downloads",
                                accentColor = Color.White.copy(0.5f)
                            )
                        }
                        itemsIndexed(ytHistory) { idx, entry ->
                            AnimatedVisibility(
                                visible = true,
                                enter = fadeIn(tween(300, delayMillis = (idx * 30).coerceAtMost(400)))
                            ) {
                                HistoryEntryCard(
                                    entry = entry,
                                    onDelete = { ytViewModel.removeYtHistoryEntry(entry.id) }
                                )
                            }
                        }
                    }

                    // ── EMPTY STATE ──────────────────────────────────────────
                    if (ongoing.isEmpty() && recentSession.isEmpty() && ytHistory.isEmpty()) {
                        item { EmptyHistoryState() }
                    }

                    item { Spacer(Modifier.height(40.dp)) }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = Color(0xFF1A1A1A),
            title = {
                Text("Clear All History", color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "This removes all saved download records. Ongoing downloads are not affected.",
                    color = Color.White.copy(0.7f)
                )
            },
            confirmButton = {
                Button(
                    onClick = { ytViewModel.clearYtHistory(); showClearConfirm = false },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) { Text("Clear All") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Cancel", color = Color.White.copy(0.6f))
                }
            },
            shape = RoundedCornerShape(20.dp)
        )
    }
}

// ── Section header ────────────────────────────────────────────────────────────

@Composable
private fun SectionHeader(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    accentColor: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        icon()
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(subtitle, color = accentColor.copy(alpha = 0.7f), fontSize = 11.sp)
        }
    }
}

// ── Pulsing download icon for active section ──────────────────────────────────

@Composable
private fun PulsingDownloadIcon() {
    val inf = rememberInfiniteTransition(label = "pulse")
    val alpha by inf.animateFloat(
        initialValue = 0.5f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(700, easing = LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ), label = "alpha"
    )
    Icon(
        Icons.Default.Download, null,
        tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
        modifier = Modifier.size(18.dp)
    )
}

// ── Active download card ──────────────────────────────────────────────────────

@Composable
private fun ActiveDownloadCard(
    dl: ActiveDownload,
    isPausedAll: Boolean,
    onCancel: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit
) {
    val isPaused = dl.paused
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 5.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isPaused) Color(0xFF1A1000) else Color(0xFF1A0A0A)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (dl.isAudioOnly) Icons.Default.AudioFile else Icons.Default.VideoFile,
                        null,
                        tint = if (isPaused) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        dl.title,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (dl.isAudioOnly) "Audio" else "Video",
                            color = (if (isPaused) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary).copy(alpha = 0.8f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (dl.bytesTotal > 0) {
                            Text(
                                "${fmtBytes(dl.bytesDownloaded)} / ${fmtBytes(dl.bytesTotal)}",
                                color = Color.White.copy(0.45f),
                                fontSize = 10.sp
                            )
                        }
                    }
                }
                // Speed chip (only when not paused)
                if (!isPaused && dl.speedBps > 0L) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                    ) {
                        Text(
                            fmtSpeed(dl.speedBps),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                // Paused badge
                if (isPaused) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFFFFB300).copy(alpha = 0.15f)
                    ) {
                        Text(
                            "Paused",
                            color = Color(0xFFFFB300),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                // Progress %
                Text(
                    "${dl.progress}%",
                    color = when {
                        isPaused -> Color(0xFFFFB300)
                        dl.progress >= 95 -> Color(0xFF4CAF50)
                        else -> Color.White
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }

            Spacer(Modifier.height(10.dp))

            if (!isPaused) {
                val inf = rememberInfiniteTransition(label = "barShimmer")
                val shimmerAlpha by inf.animateFloat(
                    initialValue = 0.85f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        tween(900, easing = LinearEasing),
                        repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
                    ), label = "shimmerAlpha"
                )
                LinearProgressIndicator(
                    progress = { dl.progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = shimmerAlpha),
                    trackColor = Color.White.copy(0.1f)
                )
            } else {
                LinearProgressIndicator(
                    progress = { dl.progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = Color(0xFFFFB300),
                    trackColor = Color.White.copy(0.1f)
                )
            }

            // Phase label + action buttons
            val phaseLabel = when {
                isPaused -> "Paused at ${dl.progress}%"
                dl.progress >= 95 -> "Finishing up…"
                dl.progress >= 60 && !dl.isAudioOnly -> "Downloading audio track…"
                dl.progress > 0 -> "Downloading…"
                else -> "Queued"
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    phaseLabel,
                    color = if (isPaused) Color(0xFFFFB300).copy(0.7f) else Color.White.copy(0.4f),
                    fontSize = 10.sp,
                    modifier = Modifier.weight(1f)
                )
                // Pause / Resume button
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFFFFB300).copy(alpha = 0.13f),
                    modifier = Modifier.clickable { if (isPaused) onResumeAll() else onPauseAll() }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                            null,
                            tint = Color(0xFFFFB300),
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            if (isPaused) "Resume" else "Pause",
                            color = Color(0xFFFFB300),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                // Cancel button
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White.copy(alpha = 0.08f),
                    modifier = Modifier.clickable { onCancel() }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            Icons.Default.Cancel,
                            null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            "Cancel",
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

// ── Session (just-completed) card ─────────────────────────────────────────────

@Composable
private fun SessionDownloadCard(dl: ActiveDownload, onDelete: () -> Unit) {
    val success = dl.done && !dl.failed
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (success) Color(0xFF0A1A0A) else Color(0xFF1A0A0A)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                if (success) Icons.Default.CheckCircle else Icons.Default.Error,
                null,
                tint = if (success) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    dl.title,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (success) "Completed · ${if (dl.isAudioOnly) "Audio" else "Video"}"
                    else "Failed",
                    color = if (success) MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                    fontSize = 11.sp
                )
            }
        }
    }
}

// ── Persistent history entry card ─────────────────────────────────────────────

@Composable
private fun HistoryEntryCard(
    entry: YtDownloadHistoryEntry,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF161616))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Status circle
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(
                        if (entry.succeeded) Color(0xFF4CAF50).copy(0.12f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (entry.succeeded) {
                        if (entry.isAudioOnly) Icons.Default.AudioFile else Icons.Default.VideoFile
                    } else Icons.Default.Error,
                    null,
                    tint = if (entry.succeeded) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    entry.title,
                    color = Color.White,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(
                        text = if (entry.succeeded) "Done" else "Failed",
                        color = if (entry.succeeded) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                    )
                    StatusPill(
                        text = if (entry.isAudioOnly) "Audio" else "Video",
                        color = Color(0xFF2196F3)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    fmtDate(entry.timestampMs),
                    color = Color.White.copy(0.35f),
                    fontSize = 10.sp
                )
                if (entry.outputPath.isNotBlank()) {
                    val context = LocalContext.current
                    Spacer(Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = Color(0xFF00BCD4).copy(0.6f),
                            modifier = Modifier.size(11.dp).padding(top = 1.dp)
                        )
                        Text(
                            entry.outputPath,
                            color = Color(0xFF00BCD4),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                val clipboard = context.getSystemService(AndroidContext.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("path", entry.outputPath))
                            },
                            modifier = Modifier.size(20.dp)
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = "Copy path",
                                tint = Color(0xFF00BCD4).copy(0.7f),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
                if (!entry.succeeded && entry.errorMsg.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        entry.errorMsg,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    Icons.Default.Delete,
                    "Delete",
                    tint = Color.White.copy(0.3f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(20.dp), color = color.copy(alpha = 0.14f)) {
        Text(
            text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

// ── Empty state ────────────────────────────────────────────────────────────────

@Composable
private fun EmptyHistoryState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 80.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.History, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
        }
        Text(
            "No Downloads Yet",
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Downloads you start will appear here with\nlive progress and speed.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(horizontal = 32.dp)
        )
    }
}
