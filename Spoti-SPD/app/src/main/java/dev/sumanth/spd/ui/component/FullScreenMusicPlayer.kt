package dev.sumanth.spd.ui.component

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.sumanth.spd.model.LocalSong
import dev.sumanth.spd.ui.component.SleepTimerDialog
import dev.sumanth.spd.ui.components.CoverArtUpdate
import dev.sumanth.spd.ui.components.EditSongSheet
import dev.sumanth.spd.ui.theme.SpotifyGreen
import dev.sumanth.spd.ui.viewmodel.HomeScreenViewModel
import dev.sumanth.spd.ui.viewmodel.RepeatMode
import dev.sumanth.spd.utils.SongMetadataEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import java.io.File
import java.util.Locale

// ── Helpers ───────────────────────────────────────────────────────────────────

private fun formatSeconds(seconds: Float): String {
    val total = seconds.toInt().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun buildAudioMetaLabel(bitrate: Int?, sampleRate: Int?, mimeType: String?): String? {
    val format = when {
        mimeType?.contains("flac", ignoreCase = true) == true -> "FLAC"
        mimeType?.contains("mp3",  ignoreCase = true) == true -> "MP3"
        mimeType?.contains("aac",  ignoreCase = true) == true -> "AAC"
        mimeType?.contains("ogg",  ignoreCase = true) == true -> "OGG"
        mimeType?.contains("opus", ignoreCase = true) == true -> "OPUS"
        mimeType?.contains("wav",  ignoreCase = true) == true -> "WAV"
        mimeType?.contains("m4a",  ignoreCase = true) == true -> "M4A"
        else -> null
    }
    val parts = buildList {
        sampleRate?.takeIf { it > 0 }?.let { add(String.format(Locale.US, "%.1f kHz", it / 1000.0)) }
        bitrate?.takeIf   { it > 0 }?.let { add("${it / 1000} kbps") }
        format?.let { add(it) }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" \u2022 ")
}

// ── Press-state enum for weight animation ─────────────────────────────────────

private enum class PlaybackBtnType { NONE, PREVIOUS, PLAY_PAUSE, NEXT }

// ── ToggleSegmentButton ───────────────────────────────────────────────────────
// Faithful port of PixelPlayer's ToggleSegmentButtonContainer using ImageVector icons.

@Composable
private fun SpdToggleSegmentButton(
    modifier: Modifier,
    active: Boolean,
    activeColor: Color,
    inactiveColor: Color,
    activeContentColor: Color,
    inactiveContentColor: Color,
    activeCornerRadius: Dp,
    onClick: () -> Unit,
    imageVector: ImageVector,
    contentDesc: String,
) {
    val bgColor by animateColorAsState(
        targetValue = if (active) activeColor else inactiveColor,
        animationSpec = tween(durationMillis = 250),
        label = "tsb_bg_$contentDesc"
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (active) activeCornerRadius else 8.dp,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "tsb_corner_$contentDesc"
    )
    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(cornerRadius))
            .background(bgColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(modifier = Modifier.padding(horizontal = 10.dp)) {
            Icon(
                imageVector = imageVector,
                contentDescription = contentDesc,
                tint = if (active) activeContentColor else inactiveContentColor,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

// ── BottomToggleRow ───────────────────────────────────────────────────────────
// Faithful port of PixelPlayer's BottomToggleRow with AbsoluteSmoothCornerShape container.

@Composable
private fun SpdBottomToggleRow(
    isShuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    isFavorite: Boolean,
    onShuffleToggle: () -> Unit,
    onRepeatToggle: () -> Unit,
    onFavoriteToggle: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.White.copy(alpha = 0.14f),
    inactiveColor: Color = Color.White.copy(alpha = 0.20f),
    inactiveContentColor: Color = Color.White.copy(alpha = 0.72f),
) {
    val rowCorners = 60.dp
    Box(
        modifier = modifier
            .height(66.dp)
            .background(
                color = containerColor,
                shape = AbsoluteSmoothCornerShape(
                    cornerRadiusBL = rowCorners, smoothnessAsPercentTR = 60,
                    cornerRadiusBR = rowCorners, smoothnessAsPercentBL = 60,
                    cornerRadiusTL = rowCorners, smoothnessAsPercentBR = 60,
                    cornerRadiusTR = rowCorners, smoothnessAsPercentTL = 60
                )
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SpdToggleSegmentButton(
                modifier = Modifier.weight(1f),
                active = isShuffleEnabled,
                activeColor = SpotifyGreen,
                inactiveColor = inactiveColor,
                activeContentColor = Color.Black,
                inactiveContentColor = inactiveContentColor,
                activeCornerRadius = rowCorners,
                onClick = onShuffleToggle,
                imageVector = Icons.Rounded.Shuffle,
                contentDesc = "Shuffle"
            )
            SpdToggleSegmentButton(
                modifier = Modifier.weight(1f),
                active = repeatMode != RepeatMode.NONE,
                activeColor = SpotifyGreen,
                inactiveColor = inactiveColor,
                activeContentColor = Color.Black,
                inactiveContentColor = inactiveContentColor,
                activeCornerRadius = rowCorners,
                onClick = onRepeatToggle,
                imageVector = when (repeatMode) {
                    RepeatMode.ONE -> Icons.Rounded.RepeatOne
                    else -> Icons.Rounded.Repeat
                },
                contentDesc = "Repeat"
            )
            SpdToggleSegmentButton(
                modifier = Modifier.weight(1f),
                active = isFavorite,
                activeColor = Color(0xFFE91E63),
                inactiveColor = inactiveColor,
                activeContentColor = Color.White,
                inactiveContentColor = inactiveContentColor,
                activeCornerRadius = rowCorners,
                onClick = onFavoriteToggle,
                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDesc = "Favorite"
            )
        }
    }
}

// ── AnimatedPlaybackControls ──────────────────────────────────────────────────
// Faithful port: CircleShape prev/next; AbsoluteSmoothCornerShape morphing play/pause;
// weight-based press animation; Crossfade icon.

@Composable
private fun SpdAnimatedPlaybackControls(
    isPlaying: Boolean,
    isLoading: Boolean,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 80.dp,
    colorSkip: Color = Color.White.copy(alpha = 0.15f),
    colorPlayPause: Color = SpotifyGreen,
    tintSkip: Color = Color.White,
    tintPlayPause: Color = Color.Black,
) {
    var lastClicked by remember { mutableStateOf(PlaybackBtnType.NONE) }
    var clickTrigger by remember { mutableStateOf(0) }
    val coroutineScope = rememberCoroutineScope()

    // Auto-release the press state after a delay
    LaunchedEffect(lastClicked, clickTrigger) {
        if (lastClicked != PlaybackBtnType.NONE) {
            val releaseDelay = when (lastClicked) {
                PlaybackBtnType.NEXT, PlaybackBtnType.PREVIOUS -> 600L
                else -> 220L
            }
            delay(releaseDelay)
            lastClicked = PlaybackBtnType.NONE
        }
    }

    // Morph corner radius: pill (60dp) when paused → rounded rect (26dp) when playing
    val playCorner by animateDpAsState(
        targetValue = if (isPlaying) 26.dp else 60.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "playCorner"
    )

    val pressSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    fun weightFor(btn: PlaybackBtnType): Float = when (lastClicked) {
        btn -> 1.1f
        PlaybackBtnType.NONE -> 1f
        else -> 0.65f
    }

    Box(modifier = modifier.fillMaxWidth().height(height)) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Previous — CircleShape
            val prevWeight by animateFloatAsState(
                targetValue = weightFor(PlaybackBtnType.PREVIOUS),
                animationSpec = pressSpec,
                label = "prevWeight"
            )
            Box(
                modifier = Modifier
                    .weight(prevWeight)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(colorSkip)
                    .clickable {
                        lastClicked = PlaybackBtnType.PREVIOUS
                        clickTrigger++
                        coroutineScope.launch { delay(180); onPrevious() }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "Previous",
                    tint = tintSkip,
                    modifier = Modifier.size(32.dp)
                )
            }

            // Play/Pause — AbsoluteSmoothCornerShape morphs on isPlaying
            val playWeight by animateFloatAsState(
                targetValue = weightFor(PlaybackBtnType.PLAY_PAUSE),
                animationSpec = pressSpec,
                label = "playWeight"
            )
            Box(
                modifier = Modifier
                    .weight(playWeight)
                    .fillMaxHeight()
                    .graphicsLayer {
                        clip = true
                        shape = AbsoluteSmoothCornerShape(
                            cornerRadiusTL = playCorner, smoothnessAsPercentTL = 60,
                            cornerRadiusTR = playCorner, smoothnessAsPercentTR = 60,
                            cornerRadiusBL = playCorner, smoothnessAsPercentBL = 60,
                            cornerRadiusBR = playCorner, smoothnessAsPercentBR = 60
                        )
                    }
                    .background(colorPlayPause)
                    .clickable {
                        lastClicked = PlaybackBtnType.PLAY_PAUSE
                        clickTrigger++
                        onPlayPause()
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        color = tintPlayPause,
                        strokeWidth = 3.dp
                    )
                } else {
                    Crossfade(
                        targetState = isPlaying,
                        animationSpec = tween(150),
                        label = "playPauseCrossfade"
                    ) { playing ->
                        Icon(
                            imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (playing) "Pause" else "Play",
                            tint = tintPlayPause,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
            }

            // Next — CircleShape
            val nextWeight by animateFloatAsState(
                targetValue = weightFor(PlaybackBtnType.NEXT),
                animationSpec = pressSpec,
                label = "nextWeight"
            )
            Box(
                modifier = Modifier
                    .weight(nextWeight)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(colorSkip)
                    .clickable {
                        lastClicked = PlaybackBtnType.NEXT
                        clickTrigger++
                        coroutineScope.launch { delay(180); onNext() }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Next",
                    tint = tintSkip,
                    modifier = Modifier.size(32.dp)
                )
            }
        }
    }
}

// ── Main Composable ───────────────────────────────────────────────────────────

@Composable
fun FullScreenMusicPlayer(viewModel: HomeScreenViewModel) {
    BackHandler(enabled = viewModel.isFullPlayerVisible) {
        viewModel.hideFullPlayer()
    }

    AnimatedVisibility(
        visible = viewModel.isFullPlayerVisible,
        enter = slideInVertically(
            initialOffsetY = { it },
            animationSpec = tween(320, easing = FastOutSlowInEasing)
        ) + fadeIn(tween(250)),
        exit = slideOutVertically(
            targetOffsetY = { it },
            animationSpec = tween(280, easing = FastOutSlowInEasing)
        ) + fadeOut(tween(200))
    ) {
        val context       = LocalContext.current
        val editScope     = rememberCoroutineScope()
        val song          = viewModel.getCurrentSong()
        val albumArtUri   = viewModel.currentSongAlbumArt
        val isPlaying     = viewModel.isPlaying || viewModel.isServicePlaying
        val isLoading     = viewModel.isPlayerLoading || viewModel.serviceIsLoading

        // ── Lazy lyrics loading via JAudioTagger ──────────────────────────────
        val currentFilePath = viewModel.localPlaybackQueue.getOrNull(viewModel.currentQueueIndex)?.filePath
        var loadedLyrics by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(currentFilePath) {
            loadedLyrics = null
            val path = currentFilePath ?: return@LaunchedEffect
            // Use pre-loaded value if already in queue item; otherwise deep-read
            val queued = viewModel.currentSongLyrics
            if (!queued.isNullOrBlank()) { loadedLyrics = queued; return@LaunchedEffect }
            loadedLyrics = SongMetadataEditor.readDeepMetadata(path).lyrics
        }

        // ── Palette-derived background ────────────────────────────────────────
        var dominantColor by remember { mutableStateOf(Color(0xFF1A6640)) }
        LaunchedEffect(albumArtUri) {
            withContext(Dispatchers.IO) {
                try {
                    val path    = albumArtUri ?: return@withContext
                    val bitmap  = BitmapFactory.decodeFile(path) ?: return@withContext
                    val palette = Palette.from(bitmap).generate()
                    // Prefer vibrant, fall back to dark vibrant, then dominant
                    val swatch  = palette.vibrantSwatch
                        ?: palette.darkVibrantSwatch
                        ?: palette.dominantSwatch
                    swatch?.let { dominantColor = Color(it.rgb) }
                    bitmap.recycle()
                } catch (_: Exception) {}
            }
        }
        val bgTop    = lerp(dominantColor, Color.Black, 0.12f)
        val bgBottom = lerp(dominantColor, Color.Black, 0.72f)

        // ── Sheet / dialog state ──────────────────────────────────────────────
        var showLyricsSheet    by remember { mutableStateOf(false) }
        var showQueueSheet     by remember { mutableStateOf(false) }
        var showNoLyricsDialog by remember { mutableStateOf(false) }
        var showEditSheet      by remember { mutableStateOf(false) }

        // Build an editable LocalSong from the current playback item so EditSongSheet
        // can pre-fill its form. Missing fields (album, duration, etc.) use defaults;
        // EditSongSheet lazy-reads full tags from disk via JAudioTagger anyway.
        val currentPlaybackItem = viewModel.localPlaybackQueue.getOrNull(viewModel.currentQueueIndex)
        val editableSong = remember(currentPlaybackItem) {
            currentPlaybackItem?.let {
                LocalSong(
                    filePath    = it.filePath,
                    title       = it.title,
                    artist      = it.artist,
                    album       = "",
                    duration    = 0L,
                    size        = 0L,
                    dateModified = 0L,
                    albumArtUri  = it.albumArtUri,
                    bitrate      = it.bitrate,
                    sampleRate   = it.sampleRate,
                    mimeType     = it.mimeType,
                    lyrics       = it.lyrics,
                )
            }
        }

        val audioMeta = remember(
            viewModel.currentSongBitrate,
            viewModel.currentSongSampleRate,
            viewModel.currentSongMimeType
        ) {
            buildAudioMetaLabel(
                viewModel.currentSongBitrate,
                viewModel.currentSongSampleRate,
                viewModel.currentSongMimeType
            )
        }

        val artScale by animateFloatAsState(
            targetValue = if (!isPlaying && !isLoading) 0.93f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow
            ),
            label = "artScale"
        )
        val currentTimeSec = viewModel.displayCurrentTime
        val durationSec    = viewModel.displayDuration

        // ── Root box ──────────────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(bgTop, bgBottom)))
        ) {
            // ── Main column ───────────────────────────────────────────────────
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.systemBars)
                    .padding(horizontal = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {

                // ── Top bar ───────────────────────────────────────────────────
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Collapse button
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.13f))
                            .clickable { viewModel.hideFullPlayer() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Collapse player",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    Text(
                        text = "Now Playing",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White.copy(alpha = 0.90f)
                    )

                    // Right side: Edit + Queue — two icons like PixelPlayer
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Edit song icon
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.13f))
                                .clickable { if (editableSong != null) showEditSheet = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Edit,
                                contentDescription = "Edit song",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        // Queue pill button — asymmetric rounded corners like PixelPlayer
                        Box(
                            modifier = Modifier
                                .clip(
                                    RoundedCornerShape(
                                        topStart = 6.dp, topEnd = 50.dp,
                                        bottomStart = 6.dp, bottomEnd = 50.dp
                                    )
                                )
                                .background(Color.White.copy(alpha = 0.13f))
                                .clickable { showQueueSheet = true }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.QueueMusic,
                                contentDescription = "Queue",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                // ── Album art ─────────────────────────────────────────────────
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val artSize = minOf(maxWidth, maxHeight)
                    Box(
                        modifier = Modifier
                            .size(artSize)
                            .graphicsLayer { scaleX = artScale; scaleY = artScale }
                            .shadow(
                                elevation = 32.dp,
                                shape = AbsoluteSmoothCornerShape(
                                    cornerRadiusTL = 20.dp, smoothnessAsPercentTL = 60,
                                    cornerRadiusTR = 20.dp, smoothnessAsPercentTR = 60,
                                    cornerRadiusBL = 20.dp, smoothnessAsPercentBL = 60,
                                    cornerRadiusBR = 20.dp, smoothnessAsPercentBR = 60
                                ),
                                ambientColor = dominantColor.copy(alpha = 0.4f),
                                spotColor    = dominantColor.copy(alpha = 0.4f)
                            )
                            .graphicsLayer {
                                clip = true
                                shape = AbsoluteSmoothCornerShape(
                                    cornerRadiusTL = 20.dp, smoothnessAsPercentTL = 60,
                                    cornerRadiusTR = 20.dp, smoothnessAsPercentTR = 60,
                                    cornerRadiusBL = 20.dp, smoothnessAsPercentBL = 60,
                                    cornerRadiusBR = 20.dp, smoothnessAsPercentBR = 60
                                )
                            }
                    ) {
                        if (albumArtUri != null) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(File(albumArtUri))
                                    .crossfade(true)
                                    .build(),
                                contentDescription = "Album art",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.linearGradient(
                                            listOf(SpotifyGreen, Color(0xFF145214))
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = Color.Black.copy(alpha = 0.35f),
                                    modifier = Modifier.size(72.dp)
                                )
                            }
                        }
                    }
                }

                // ── Song metadata + lyrics button ─────────────────────────────
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = song?.title ?: "No song selected",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (isPlaying)
                                Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            else Modifier
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = song?.artist ?: "",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White.copy(alpha = 0.62f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (isPlaying)
                                Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            else Modifier
                        )
                    }

                    // FilledIconButton for lyrics — matching PixelPlayer portrait layout
                    FilledIconButton(
                        onClick = {
                            if (!loadedLyrics.isNullOrBlank()) showLyricsSheet = true
                            else showNoLyricsDialog = true
                        },
                        modifier = Modifier
                            .padding(start = 10.dp)
                            .size(44.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Color.White.copy(alpha = 0.13f),
                            contentColor   = Color.White
                        )
                    ) {
                        Icon(
                            Icons.Rounded.Lyrics,
                            contentDescription = "Lyrics",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // ── Progress ──────────────────────────────────────────────────
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            formatSeconds(currentTimeSec),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.55f),
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            formatSeconds(durationSec),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.55f),
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Slider(
                        value = currentTimeSec.coerceIn(0f, durationSec.coerceAtLeast(1f)),
                        onValueChange = { viewModel.seekTo(it) },
                        valueRange = 0f..durationSec.coerceAtLeast(1f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp),
                        colors = SliderDefaults.colors(
                            thumbColor        = Color.White,
                            activeTrackColor  = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                        )
                    )

                    if (!audioMeta.isNullOrBlank()) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color.White.copy(alpha = 0.10f)
                            ) {
                                Text(
                                    text = audioMeta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.75f),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                    maxLines = 1
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }

                Spacer(Modifier.height(14.dp))

                // ── Animated transport controls ────────────────────────────────
                SpdAnimatedPlaybackControls(
                    isPlaying  = isPlaying,
                    isLoading  = isLoading,
                    onPrevious = { viewModel.previousSong() },
                    onPlayPause = { viewModel.togglePlayPause() },
                    onNext     = { viewModel.nextSong() },
                    modifier   = Modifier.fillMaxWidth(),
                    height     = 80.dp
                )

                Spacer(Modifier.height(12.dp))

                // ── Bottom toggle row ──────────────────────────────────────────
                SpdBottomToggleRow(
                    isShuffleEnabled = viewModel.displayIsShuffleMode,
                    repeatMode       = viewModel.displayRepeatMode,
                    isFavorite       = viewModel.displayIsFavorite,
                    onShuffleToggle  = { viewModel.toggleShuffle() },
                    onRepeatToggle   = { viewModel.toggleRepeatMode() },
                    onFavoriteToggle = { viewModel.toggleFavorite() },
                    modifier         = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(26.dp))
            }

            // ── Lyrics sheet overlay ──────────────────────────────────────────
            AnimatedVisibility(
                visible = showLyricsSheet,
                enter = slideInVertically(initialOffsetY = { it / 5 }) + fadeIn(tween(220)),
                exit  = slideOutVertically(targetOffsetY = { it / 5 }) + fadeOut(tween(180))
            ) {
                SpdLyricsSheet(
                    lyrics          = loadedLyrics,
                    songTitle       = song?.title  ?: "",
                    songArtist      = song?.artist ?: "",
                    albumArtUri     = albumArtUri,
                    isPlaying       = isPlaying,
                    isLoading       = isLoading,
                    currentTimeSec  = currentTimeSec,
                    durationSec     = durationSec,
                    onSeek          = { viewModel.seekTo(it) },
                    onPrevious      = { viewModel.previousSong() },
                    onPlayPause     = { viewModel.togglePlayPause() },
                    onNext          = { viewModel.nextSong() },
                    onDismiss       = { showLyricsSheet = false },
                    backgroundColor = bgTop
                )
            }

            // ── Queue sheet overlay ────────────────────────────────────────────
            AnimatedVisibility(
                visible = showQueueSheet,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(tween(260)),
                exit  = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(200))
            ) {
                SpdQueueSheet(
                    queue              = viewModel.localPlaybackQueue,
                    currentIndex       = viewModel.currentQueueIndex,
                    isPlaying          = isPlaying,
                    isShuffleEnabled   = viewModel.displayIsShuffleMode,
                    repeatMode         = viewModel.displayRepeatMode,
                    onSongClick        = { idx -> viewModel.playFromQueueIndex(idx) },
                    onShuffleToggle    = { viewModel.toggleShuffle() },
                    onRepeatToggle     = { viewModel.toggleRepeatMode() },
                    onSleepTimerClick  = { viewModel.openSleepTimerDialog() },
                    onRemoveFromQueue  = { idx -> viewModel.removeFromQueueAt(idx) },
                    onClearQueue       = { viewModel.clearQueue() },
                    onDismiss          = { showQueueSheet = false },
                    backgroundColor    = bgBottom
                )
            }
        }

        // ── No-lyrics dialog ──────────────────────────────────────────────────
        if (showNoLyricsDialog) {
            SpdNoLyricsDialog(
                songTitle = song?.title ?: "",
                onDismiss = { showNoLyricsDialog = false }
            )
        }

        // ── Sleep timer dialog ────────────────────────────────────────────────
        if (viewModel.showSleepTimerDialog) {
            SleepTimerDialog(
                currentRemainingSeconds = viewModel.sleepTimerRemainingSeconds,
                onSet     = { seconds -> viewModel.setSleepTimer(seconds) },
                onCancel  = { viewModel.cancelSleepTimer() },
                onDismiss = { viewModel.closeSleepTimerDialog() }
            )
        }

        // ── Edit song sheet ───────────────────────────────────────────────────
        if (editableSong != null) {
            EditSongSheet(
                visible   = showEditSheet,
                song      = editableSong,
                onDismiss = { showEditSheet = false },
                onSave    = { title, artist, album, albumArtist, composer, genre, lyrics,
                              trackNumber, discNumber, replayGainTrack, replayGainAlbum, coverArtUpdate ->
                    editScope.launch {
                        SongMetadataEditor.editSongMetadata(
                            context                  = context,
                            filePath                 = editableSong.filePath,
                            newTitle                 = title,
                            newArtist                = artist,
                            newAlbum                 = album,
                            newAlbumArtist           = albumArtist.takeIf { it.isNotBlank() },
                            newComposer              = composer.takeIf { it.isNotBlank() },
                            newGenre                 = genre,
                            newLyrics                = lyrics,
                            newTrackNumber           = trackNumber,
                            newDiscNumber            = discNumber,
                            newReplayGainTrackGainDb = replayGainTrack,
                            newReplayGainAlbumGainDb = replayGainAlbum,
                            coverArtUpdate           = coverArtUpdate
                        )
                    }
                    showEditSheet = false
                }
            )
        }
    }
}
