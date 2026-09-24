package dev.sumanth.spd.ui.component

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.sumanth.spd.ui.theme.SpotifyGreen
import java.io.File

/**
 * Full-screen lyrics overlay — port of PixelPlayer's LyricsSheet.
 * Header: back arrow + circular album art + song title/artist + MoreVert
 * Content: per-line display with position-based highlight (Synced) or plain text (Static)
 * Bottom: progress slider + green play/pause circle + Synced|Static tabs + MoreVert
 */
@Composable
fun SpdLyricsSheet(
    lyrics: String?,
    songTitle: String,
    songArtist: String,
    albumArtUri: String?,
    isPlaying: Boolean,
    isLoading: Boolean,
    currentTimeSec: Float,
    durationSec: Float,
    onSeek: (Float) -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    backgroundColor: Color = Color(0xFF0D1B0F),
) {
    BackHandler { onDismiss() }

    val context = LocalContext.current
    val bgBottom = lerp(backgroundColor, Color.Black, 0.50f)

    // Tab state: true = Synced, false = Static
    var isSyncedTab by remember { mutableStateOf(true) }

    // Split lyrics into individual lines for synced view
    val lyricsLines = remember(lyrics) {
        lyrics?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()
    }

    // Approximate current line based on playback position
    val currentLineIndex = remember(currentTimeSec, durationSec, lyricsLines) {
        if (lyricsLines.isEmpty() || durationSec <= 0f) -1
        else {
            val fraction = (currentTimeSec / durationSec).coerceIn(0f, 1f)
            (fraction * lyricsLines.size).toInt().coerceIn(0, lyricsLines.size - 1)
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(currentLineIndex) {
        if (currentLineIndex >= 0 && isSyncedTab) {
            listState.animateScrollToItem(
                index = (currentLineIndex - 2).coerceAtLeast(0)
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(backgroundColor, bgBottom)))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            // ── Header row ────────────────────────────────────────────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Back arrow
                IconButton(onClick = onDismiss) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Close lyrics",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }

                // Circular album art thumbnail
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (albumArtUri != null) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(File(albumArtUri))
                                .crossfade(true)
                                .build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(Modifier.width(10.dp))

                // Song title + artist (take remaining space)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = songTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (songArtist.isNotBlank()) {
                        Text(
                            text = songArtist,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.60f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // More options
                IconButton(onClick = { /* more options */ }) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = "More options",
                        tint = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // ── Lyrics content ────────────────────────────────────────────────
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (!lyrics.isNullOrBlank()) {
                    if (isSyncedTab && lyricsLines.isNotEmpty()) {
                        // Synced view: per-line with highlighted current line
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            item { Spacer(Modifier.height(16.dp)) }
                            itemsIndexed(lyricsLines) { index, line ->
                                LyricsLine(
                                    text = line,
                                    isActive = index == currentLineIndex,
                                    isPast = index < currentLineIndex
                                )
                            }
                            item { Spacer(Modifier.height(40.dp)) }
                        }
                    } else {
                        // Static view: full scrollable text block
                        val scrollState = rememberScrollState()
                        Text(
                            text = lyrics,
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White.copy(alpha = 0.88f),
                            textAlign = TextAlign.Center,
                            lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.7f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 28.dp)
                                .verticalScroll(scrollState)
                                .padding(vertical = 16.dp)
                        )
                    }
                } else {
                    // No lyrics state
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(32.dp)
                    ) {
                        Icon(
                            Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.22f),
                            modifier = Modifier.size(60.dp)
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "No lyrics available",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White.copy(alpha = 0.45f),
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Add lyrics via Edit Song in the options menu",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.28f),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            // ── Bottom controls ───────────────────────────────────────────────
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Progress slider row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Play/Pause circle
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(SpotifyGreen)
                            .clickable { onPlayPause() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = Color.Black,
                                strokeWidth = 3.dp
                            )
                        } else {
                            Crossfade(
                                targetState = isPlaying,
                                animationSpec = tween(150),
                                label = "lyricsPlayPause"
                            ) { playing ->
                                Icon(
                                    imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (playing) "Pause" else "Play",
                                    tint = Color.Black,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(12.dp))

                    // Seek slider
                    Slider(
                        value = currentTimeSec.coerceIn(0f, durationSec.coerceAtLeast(1f)),
                        onValueChange = onSeek,
                        valueRange = 0f..durationSec.coerceAtLeast(1f),
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = SpotifyGreen,
                            activeTrackColor = SpotifyGreen,
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                        )
                    )
                }

                Spacer(Modifier.height(8.dp))

                // Tab row: Synced | Static + MoreVert
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Tab pills row
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.10f))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Synced tab
                        val syncedBg by animateColorAsState(
                            targetValue = if (isSyncedTab) SpotifyGreen else Color.Transparent,
                            animationSpec = tween(200),
                            label = "syncedBg"
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(syncedBg)
                                .clickable { isSyncedTab = true }
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Synced",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSyncedTab) Color.Black else Color.White.copy(alpha = 0.65f)
                            )
                        }

                        // Static tab
                        val staticBg by animateColorAsState(
                            targetValue = if (!isSyncedTab) Color.White.copy(alpha = 0.15f) else Color.Transparent,
                            animationSpec = tween(200),
                            label = "staticBg"
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(staticBg)
                                .clickable { isSyncedTab = false }
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Static",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (!isSyncedTab) Color.White else Color.White.copy(alpha = 0.65f)
                            )
                        }
                    }

                    // More options
                    IconButton(onClick = { /* more options */ }) {
                        Icon(
                            Icons.Rounded.MoreVert,
                            contentDescription = "More options",
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

// ── Per-line lyrics composable ────────────────────────────────────────────────

@Composable
private fun LyricsLine(
    text: String,
    isActive: Boolean,
    isPast: Boolean,
) {
    val textColor by animateColorAsState(
        targetValue = when {
            isActive -> Color.White
            isPast   -> Color.White.copy(alpha = 0.42f)
            else     -> Color.White.copy(alpha = 0.55f)
        },
        animationSpec = tween(300),
        label = "lyricsLineColor_$text"
    )
    val lineHeight = if (isActive) 2.dp else 0.dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Active-line left indicator bar (like PixelPlayer)
        Box(
            modifier = Modifier
                .width(lineHeight)
                .height(if (isActive) 20.dp else 0.dp)
                .background(SpotifyGreen, RoundedCornerShape(1.dp))
        )
        if (isActive) Spacer(Modifier.width(8.dp))

        Text(
            text = text,
            style = if (isActive)
                MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            else
                MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = FontWeight.Normal,
                    fontSize = 16.sp
                ),
            color = textColor,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
