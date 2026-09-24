package dev.sumanth.spd.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.sumanth.spd.ui.viewmodel.HomeScreenViewModel
import dev.sumanth.spd.ui.viewmodel.RepeatMode
import java.io.File
import kotlin.math.roundToInt

@Composable
fun FloatingMusicPlayer(viewModel: HomeScreenViewModel = viewModel()) {
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showSpeedInputDialog by remember { mutableStateOf(false) }
    var speedInputText by remember { mutableStateOf("") }
    val context = LocalContext.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .zIndex(10f)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(
                        elevation = 20.dp,
                        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                    )
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 8.dp
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.togglePlayerCollapse() }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                        )
                    }

                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                // Mini-player album art thumbnail
                                val miniArtUri = viewModel.currentSongAlbumArt
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            Brush.linearGradient(
                                                colors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary)
                                            )
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (miniArtUri != null) {
                                        AsyncImage(
                                            model = ImageRequest.Builder(context)
                                                .data(File(miniArtUri))
                                                .crossfade(true)
                                                .build(),
                                            contentDescription = "Album art",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            Icons.Filled.MusicNote,
                                            null,
                                            tint = Color.Black,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { viewModel.showFullPlayer() }
                                ) {
                                    Text(
                                        viewModel.getCurrentSong()?.title ?: "No song selected",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        viewModel.getCurrentSong()?.artist ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(0.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { viewModel.toggleFavorite() }, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        if (viewModel.displayIsFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                        null,
                                        tint = if (viewModel.displayIsFavorite) Color(0xFFE91E63) else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                val sleepActive = viewModel.sleepTimerRemainingSeconds > 0L
                                IconButton(
                                    onClick = { viewModel.openSleepTimerDialog() },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    if (sleepActive) {
                                        val r = viewModel.sleepTimerRemainingSeconds
                                        val h = r / 3600
                                        val m = (r % 3600) / 60
                                        val s = r % 60
                                        Text(
                                            text = if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s),
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                        )
                                    } else {
                                        Icon(
                                            Icons.Filled.Timer,
                                            null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                IconButton(onClick = { viewModel.closePlayer() }, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        Icons.Filled.Close,
                                        null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                        }

                        if (viewModel.showSleepTimerDialog) {
                            SleepTimerDialog(
                                currentRemainingSeconds = viewModel.sleepTimerRemainingSeconds,
                                onSet = { viewModel.setSleepTimer(it) },
                                onCancel = { viewModel.cancelSleepTimer() },
                                onDismiss = { viewModel.closeSleepTimerDialog() }
                            )
                        }

                        AnimatedVisibility(
                            visible = !viewModel.isPlayerCollapsed,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column(
                                modifier = Modifier.padding(bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Spacer(modifier = Modifier.height(4.dp))

                                if (viewModel.isPlayerLoading) {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(2.dp)
                                            .clip(RoundedCornerShape(1.dp)),
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        viewModel.displayCurrentTime.toInt().let { "%d:%02d".format(it / 60, it % 60) },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        viewModel.displayDuration.toInt().let { "%d:%02d".format(it / 60, it % 60) },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Slider(
                                    value = viewModel.displayCurrentTime.coerceIn(0f, viewModel.displayDuration),
                                    onValueChange = { viewModel.seekTo(it) },
                                    valueRange = 0f..viewModel.displayDuration.coerceAtLeast(1f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(24.dp),
                                    colors = SliderDefaults.colors(
                                        thumbColor = MaterialTheme.colorScheme.primary,
                                        activeTrackColor = MaterialTheme.colorScheme.primary,
                                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                    )
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(onClick = { viewModel.toggleShuffle() }, modifier = Modifier.size(40.dp)) {
                                        Icon(
                                            Icons.Filled.Shuffle,
                                            null,
                                            tint = if (viewModel.displayIsShuffleMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }

                                    IconButton(onClick = { viewModel.previousSong() }, modifier = Modifier.size(44.dp)) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowBack,
                                            null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .size(58.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                            .clickable { viewModel.togglePlayPause() },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (viewModel.isPlayerLoading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(28.dp),
                                                color = Color.Black,
                                                strokeWidth = 3.dp
                                            )
                                        } else {
                                            Icon(
                                                if (viewModel.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                                null,
                                                tint = Color.Black,
                                                modifier = Modifier.size(30.dp)
                                            )
                                        }
                                    }

                                    IconButton(onClick = { viewModel.nextSong() }, modifier = Modifier.size(44.dp)) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.ArrowForward,
                                            null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }

                                    IconButton(onClick = { viewModel.toggleRepeatMode() }, modifier = Modifier.size(40.dp)) {
                                        Icon(
                                            when (viewModel.displayRepeatMode) {
                                                RepeatMode.ONE -> Icons.Filled.RepeatOne
                                                else -> Icons.Filled.Repeat
                                            },
                                            null,
                                            tint = if (viewModel.displayRepeatMode != RepeatMode.NONE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.VolumeDown,
                                        null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Slider(
                                        value = viewModel.volume,
                                        onValueChange = { viewModel.setVolume(it) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(20.dp),
                                        colors = SliderDefaults.colors(
                                            thumbColor = MaterialTheme.colorScheme.onSurface,
                                            activeTrackColor = MaterialTheme.colorScheme.onSurface,
                                            inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                        )
                                    )
                                    Icon(
                                        Icons.Filled.VolumeUp,
                                        null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    val currentSpeed = viewModel.displayPlaybackSpeed
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { showSpeedDialog = true }
                                            .padding(horizontal = 16.dp, vertical = 6.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.Speed,
                                            contentDescription = "Playback Speed",
                                            tint = if (currentSpeed != 1f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Text(
                                            text = if (currentSpeed == 1f) "1×" else "${"%.2f".format(currentSpeed).trimEnd('0').trimEnd('.')}×",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (currentSpeed != 1f) FontWeight.Bold else FontWeight.Normal,
                                            color = if (currentSpeed != 1f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = viewModel.isPlayerCollapsed,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = { viewModel.previousSong() }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, modifier = Modifier.size(20.dp))
                                }
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .clickable { viewModel.togglePlayPause() },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        if (viewModel.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        null,
                                        tint = Color.Black,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(onClick = { viewModel.nextSong() }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ── Speed dialog ──────────────────────────────────────────────────────────
    if (showSpeedDialog) {
        val speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 3.5f, 4f)
        val speedLabels = listOf(".25", ".5", ".75", "1", "1.25", "1.5", "1.75", "2", "2.5", "3", "3.5", "4")
        val currentSpeed = viewModel.displayPlaybackSpeed
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            containerColor = Color(0xFF1C1C2E),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Speed, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Playback Speed", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Current speed label + pencil for custom entry
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${"%.2f".format(currentSpeed)}×",
                            color = Color.White,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.15f))
                                .clickable {
                                    speedInputText = "%.2f".format(currentSpeed)
                                    showSpeedInputDialog = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Edit, null, tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                    }

                    // − Slider + Reset row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // − button
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.18f))
                                .clickable {
                                    val idx = speeds.indexOfFirst { kotlin.math.abs(it - currentSpeed) < 0.001f }
                                    val cur = if (idx >= 0) idx else speeds.indexOfFirst { it >= currentSpeed }.coerceAtLeast(1)
                                    if (cur > 0) viewModel.updatePlaybackSpeed(speeds[cur - 1])
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("−", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }

                        Spacer(Modifier.width(6.dp))

                        Slider(
                            value = run {
                                val idx = speeds.indexOfFirst { kotlin.math.abs(it - currentSpeed) < 0.001f }
                                if (idx >= 0) idx.toFloat()
                                else speeds.indexOfFirst { it >= currentSpeed }.coerceAtLeast(0).toFloat()
                            },
                            onValueChange = { v ->
                                val i = v.roundToInt().coerceIn(speeds.indices)
                                viewModel.updatePlaybackSpeed(speeds[i])
                            },
                            valueRange = 0f..(speeds.size - 1).toFloat(),
                            steps = speeds.size - 2,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.White.copy(0.30f),
                                activeTickColor = Color.Transparent,
                                inactiveTickColor = Color.White.copy(0.55f)
                            )
                        )

                        Spacer(Modifier.width(6.dp))

                        // + button
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.18f))
                                .clickable {
                                    val idx = speeds.indexOfFirst { kotlin.math.abs(it - currentSpeed) < 0.001f }
                                    val cur = if (idx >= 0) idx else speeds.indexOfLast { it <= currentSpeed }.coerceAtLeast(0)
                                    if (cur < speeds.size - 1) viewModel.updatePlaybackSpeed(speeds[cur + 1])
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("+", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }

                        Spacer(Modifier.width(6.dp))

                        // Reset to 1×
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.13f))
                                .clickable { viewModel.updatePlaybackSpeed(1f) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Refresh, null, tint = Color.White, modifier = Modifier.size(19.dp))
                        }
                    }

                    // Speed label ticks
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 44.dp, end = 88.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        speeds.forEachIndexed { i, speed ->
                            val isSelected = kotlin.math.abs(speed - currentSpeed) < 0.001f
                            Text(
                                speedLabels[i],
                                color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(0.42f),
                                fontSize = if (isSelected) 10.sp else 8.sp,
                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Normal
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSpeedDialog = false }) {
                    Text("Done", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // ── Custom speed input dialog ─────────────────────────────────────────────
    if (showSpeedInputDialog) {
        AlertDialog(
            onDismissRequest = { showSpeedInputDialog = false },
            containerColor = Color(0xFF1C1C2E),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Speed, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Custom Speed", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column {
                    Text(
                        "Enter any speed (0.1× – 8×)",
                        color = Color.White.copy(0.6f),
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = speedInputText,
                        onValueChange = { speedInputText = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        suffix = { Text("×", color = Color.White) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = Color.White.copy(0.4f),
                            cursorColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    val preview = speedInputText.toFloatOrNull()
                    if (preview != null) {
                        Text(
                            "Will set: ${"%.2f".format(preview.coerceIn(0.1f, 8f))}×",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val s = speedInputText.toFloatOrNull()?.coerceIn(0.1f, 8f)
                    if (s != null) viewModel.updatePlaybackSpeed(s)
                    showSpeedInputDialog = false
                }) {
                    Text("Set", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSpeedInputDialog = false }) {
                    Text("Cancel", color = Color.White.copy(0.6f))
                }
            }
        )
    }
}
