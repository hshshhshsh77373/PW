package dev.sumanth.spd.ui.component

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import dev.sumanth.spd.model.LocalVideo
import dev.sumanth.spd.utils.VideoQualityOption
import dev.sumanth.spd.utils.YoutubeAudioOption
import dev.sumanth.spd.utils.YoutubeSearchResult
import dev.sumanth.spd.utils.YoutubeVideoInfo
import dev.sumanth.spd.utils.YoutubeWatchHistoryManager
import dev.sumanth.spd.utils.withAudio
import kotlinx.coroutines.delay

private fun formatOnlineTime(ms: Long): String {
    val seconds = (ms / 1000L).coerceAtLeast(0L)
    return if (seconds >= 3600) {
        "%d:%02d:%02d".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60)
    } else {
        "%d:%02d".format(seconds / 60, seconds % 60)
    }
}

private fun estimateNetworkKbps(context: Context): Int {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val capabilities = manager?.getNetworkCapabilities(manager.activeNetwork)
    return capabilities?.linkDownstreamBandwidthKbps?.takeIf { it > 0 } ?: 2500
}

private fun chooseAutoQuality(
    qualities: List<VideoQualityOption>,
    downstreamKbps: Int
): VideoQualityOption? {
    val videoQualities = qualities.filter { !it.isAudioOnly && it.height > 0 }
    if (videoQualities.isEmpty()) return qualities.firstOrNull()

    val maxHeight = when {
        downstreamKbps < 1000 -> 360
        downstreamKbps < 2500 -> 480
        downstreamKbps < 5000 -> 720
        else -> Int.MAX_VALUE
    }
    return videoQualities
        .filter { it.height <= maxHeight }
        .maxWithOrNull(compareBy<VideoQualityOption> { it.height }.thenBy { it.label })
        ?: videoQualities.minByOrNull { it.height }
}

@Stable
class YoutubeOnlinePlayerState {
    var info: YoutubeVideoInfo? by mutableStateOf(null)
    var loading: Boolean by mutableStateOf(false)
    var queue: List<YoutubeSearchResult> by mutableStateOf(emptyList())
    var currentIndex: Int by mutableStateOf(0)
    var isPlaying: Boolean by mutableStateOf(false)
    var prefetchedInfo: Map<String, YoutubeVideoInfo> by mutableStateOf(emptyMap())
    var resumePositionMs: Long by mutableLongStateOf(0L)

    // The YouTube screen supplies this loader. It remains available while the
    // player is rendered above another tab so next/previous still work there.
    var onQueueItemSelected: ((Int) -> Unit)? = null

    private var requestId: Long = 0L

    val isActive: Boolean
        get() = info != null || loading

    fun beginRequest(): Long {
        requestId += 1L
        isPlaying = false
        return requestId
    }

    fun isCurrentRequest(id: Long): Boolean = id == requestId

    fun clear() {
        requestId += 1L
        info = null
        loading = false
        queue = emptyList()
        currentIndex = 0
        isPlaying = false
        prefetchedInfo = emptyMap()
        resumePositionMs = 0L
    }
}

@OptIn(UnstableApi::class)
@Composable
fun YoutubeOnlinePlayer(
    info: YoutubeVideoInfo?,
    loading: Boolean,
    queue: List<YoutubeSearchResult>,
    currentIndex: Int,
    prefetchedInfo: Map<String, YoutubeVideoInfo> = emptyMap(),
    resumePositionMs: Long = 0L,
    onQueueItemSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
    onPlaybackStateChanged: (Boolean, Boolean) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val player = remember {
        YoutubePlaybackEngine.createPlayer(context).apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    // Stube keeps a second silent player ahead of the visible player. The
    // shared cache then makes the queue transition immediate without
    // interrupting the current player's source.
    val bufferPlayer = remember {
        YoutubePlaybackEngine.createPlayer(context).apply {
            repeatMode = Player.REPEAT_MODE_OFF
            volume = 0f
            playWhenReady = false
        }
    }
    var fullScreen by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showAudioSheet by remember { mutableStateOf(false) }
    var autoQuality by remember(info?.url) { mutableStateOf(true) }
    var selectedQuality by remember(info?.url) {
        mutableStateOf(info?.qualities?.firstOrNull { !it.isAudioOnly })
    }
    var selectedAudio by remember(info?.url) {
        mutableStateOf(info?.audioOptions?.firstOrNull())
    }
    var networkKbps by remember(info?.url) {
        mutableStateOf(estimateNetworkKbps(context))
    }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var showMiniControls by remember { mutableStateOf(true) }
    var preparedVideoUrl by remember { mutableStateOf<String?>(null) }
    val requestedStartPosition = remember(info?.url) {
        resumePositionMs.coerceAtLeast(0L)
    }

    KeepScreenOnWhilePlaying(
        keepScreenOn = info != null &&
            (isPlaying || (isBuffering && player.playWhenReady))
    )

    val autoBaseQuality = chooseAutoQuality(info?.qualities.orEmpty(), networkKbps)
    val baseQuality = if (autoQuality) autoBaseQuality else selectedQuality
    val playbackQuality = baseQuality?.withAudio(selectedAudio)
    val usesDefaultAudio = selectedAudio?.id == info?.audioOptions?.firstOrNull()?.id
    val adaptiveDashUri = info?.adaptiveDashUri.takeIf {
        autoQuality && usesDefaultAudio
    }
    val adaptiveHlsUri = info?.hlsUrl.takeIf {
        autoQuality && usesDefaultAudio && adaptiveDashUri.isNullOrBlank()
    }

    BackHandler(enabled = info != null || loading) {
        if (fullScreen) {
            fullScreen = false
        } else {
            info?.let {
                YoutubeWatchHistoryManager.updateProgress(
                    context = context,
                    info = it,
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = player.duration.coerceAtLeast(0L)
                )
            }
            onDismiss()
        }
    }

    LaunchedEffect(
        info?.url,
        playbackQuality?.streamUrl,
        playbackQuality?.audioStreamUrl,
        adaptiveDashUri,
        adaptiveHlsUri
    ) {
        if (playbackQuality == null) {
            player.pause()
            return@LaunchedEffect
        }

        // Replacing a stream is common when the user changes quality/audio or
        // when Auto adapts to the network. Keep the current position and play
        // state for the same video instead of jumping back to the beginning.
        val sameVideo = preparedVideoUrl == info?.url
        val resumePosition = if (sameVideo) {
            player.currentPosition.coerceAtLeast(0L)
        } else {
            requestedStartPosition
        }
        val wasPlaying = sameVideo && (player.isPlaying || player.playWhenReady)

        player.setMediaSource(
            createOnlineMediaSource(
                context = context,
                quality = playbackQuality,
                adaptiveDashUri = adaptiveDashUri,
                adaptiveHlsUri = adaptiveHlsUri
            ),
            resumePosition
        )
        player.prepare()
        player.playWhenReady = if (sameVideo) wasPlaying else true
        preparedVideoUrl = info?.url
    }

    val nextInfo = queue
        .getOrNull(currentIndex + 1)
        ?.url
        ?.let(prefetchedInfo::get)
    val nextQuality = nextInfo?.let {
        chooseAutoQuality(it.qualities, estimateNetworkKbps(context))
            ?.withAudio(it.audioOptions.firstOrNull())
    }

    LaunchedEffect(nextInfo?.url, nextInfo?.adaptiveDashUri, nextQuality?.streamUrl) {
        bufferPlayer.stop()
        bufferPlayer.clearMediaItems()
        if (nextInfo == null || nextQuality == null) return@LaunchedEffect

        val nextSource = createOnlineMediaSource(
            context = context,
            quality = nextQuality,
            adaptiveDashUri = nextInfo.adaptiveDashUri,
            adaptiveHlsUri = nextInfo.hlsUrl.takeIf { nextInfo.adaptiveDashUri.isNullOrBlank() }
        )
        bufferPlayer.setMediaSource(nextSource)
        bufferPlayer.prepare()
        bufferPlayer.playWhenReady = false
    }

    LaunchedEffect(player, info?.url) {
        var lastSavedUrl: String? = null
        var lastSavedPosition = -2_000L
        while (true) {
            val playingNow = player.isPlaying
            val bufferingNow = player.playbackState == Player.STATE_BUFFERING
            if (isPlaying != playingNow || isBuffering != bufferingNow) {
                onPlaybackStateChanged(playingNow, bufferingNow)
            }
            isPlaying = playingNow
            isBuffering = bufferingNow
            position = player.currentPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
            if (
                info != null &&
                (info.url != lastSavedUrl ||
                    kotlin.math.abs(position - lastSavedPosition) >= 2_000L ||
                    (!playingNow && position != lastSavedPosition))
            ) {
                YoutubeWatchHistoryManager.updateProgress(
                    context = context,
                    info = info,
                    positionMs = position,
                    durationMs = duration
                )
                lastSavedUrl = info.url
                lastSavedPosition = position
            }
            delay(250L)
        }
    }

    fun persistWatchProgress() {
        info?.let {
            YoutubeWatchHistoryManager.updateProgress(
                context = context,
                info = it,
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = player.duration.coerceAtLeast(0L)
            )
        }
    }

    LaunchedEffect(showMiniControls, isPlaying, info?.url) {
        if (showMiniControls && isPlaying) {
            delay(3_500L)
            if (player.isPlaying) showMiniControls = false
        }
    }

    DisposableEffect(player, bufferPlayer) {
        onDispose {
            player.release()
            bufferPlayer.release()
        }
    }

    val currentVideo = info?.let {
        LocalVideo(
            filePath = it.url,
            title = it.title,
            channelName = it.channelName,
            duration = it.durationSec * 1000L,
            size = 0L,
            dateModified = 0L
        )
    }

    if (fullScreen && info != null && currentVideo != null) {
        VideoPlayerScreen(
            video = currentVideo,
            onDismiss = {
                persistWatchProgress()
                fullScreen = false
            },
            externalPlayer = player,
            manageMediaSource = false,
            onlineInfo = info,
            onlineQuality = playbackQuality,
            onlineAutoQuality = autoQuality,
            onlineAudioUrl = playbackQuality?.audioStreamUrl ?: playbackQuality?.streamUrl,
            onOnlineAudioStarted = {
                persistWatchProgress()
                player.pause()
                onDismiss()
            },
            onOnlineQualityClick = { showQualitySheet = true },
            onOnlineAudioClick = { showAudioSheet = true },
            onlinePlaylistSize = queue.size,
            onlineIndex = currentIndex,
            onOnlinePrevious = {
                if (currentIndex > 0) onQueueItemSelected(currentIndex - 1)
            },
            onOnlineNext = {
                if (currentIndex < queue.lastIndex) onQueueItemSelected(currentIndex + 1)
            }
        )
    } else {
        YoutubeMiniPlayer(
            info = info,
            loading = loading,
            player = player,
            isPlaying = isPlaying,
            buffering = isBuffering,
            position = position,
            duration = duration,
            showControls = showMiniControls,
            autoQuality = autoQuality,
            quality = baseQuality,
            audio = selectedAudio,
            canGoPrevious = currentIndex > 0,
            canGoNext = currentIndex < queue.lastIndex,
            onToggleControls = { showMiniControls = !showMiniControls },
            onPlayPause = {
                if (player.isPlaying) player.pause() else player.play()
                showMiniControls = true
            },
            onSeekBack = {
                player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                showMiniControls = true
            },
            onSeekForward = {
                val target = if (player.duration > 0L) {
                    (player.currentPosition + 10_000L).coerceAtMost(player.duration)
                } else {
                    player.currentPosition + 10_000L
                }
                player.seekTo(target)
                showMiniControls = true
            },
            onPrevious = { if (currentIndex > 0) onQueueItemSelected(currentIndex - 1) },
            onNext = { if (currentIndex < queue.lastIndex) onQueueItemSelected(currentIndex + 1) },
            onQuality = { showQualitySheet = true },
            onAudio = { showAudioSheet = true },
            onMaximize = {
                showMiniControls = true
                fullScreen = true
            },
            onClose = {
                persistWatchProgress()
                onDismiss()
            }
        )
    }

    if (showQualitySheet && info != null) {
        YoutubePickerDialog(
            title = "Playback quality",
            icon = Icons.Default.Tune,
            subtitle = "Choose an available YouTube stream",
            onDismiss = { showQualitySheet = false }
        ) {
            PickerRow(
                title = "Auto",
                subtitle = "Adapts to your connection to reduce buffering",
                selected = autoQuality,
                leadingIcon = Icons.Default.AutoAwesome,
                onClick = {
                    autoQuality = true
                    showQualitySheet = false
                }
            )
            info.qualities.filter { !it.isAudioOnly }.forEach { quality ->
                PickerRow(
                    title = quality.label,
                    subtitle = qualitySubtitle(quality),
                    selected = !autoQuality && selectedQuality?.streamUrl == quality.streamUrl,
                    leadingIcon = Icons.Default.Tune,
                    onClick = {
                        autoQuality = false
                        selectedQuality = quality
                        showQualitySheet = false
                    }
                )
            }
        }
    }

    if (showAudioSheet && info != null) {
        YoutubePickerDialog(
            title = "Audio track",
            icon = Icons.Default.Audiotrack,
            subtitle = "Select one of the audio tracks provided by YouTube",
            onDismiss = { showAudioSheet = false }
        ) {
            if (info.audioOptions.isEmpty()) {
                Text(
                    "No alternate audio tracks were provided for this video.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp)
                )
            } else {
                info.audioOptions.forEach { audio ->
                    PickerRow(
                        title = audio.label,
                        subtitle = audioSubtitle(audio),
                        selected = selectedAudio?.id == audio.id,
                        leadingIcon = Icons.Default.Audiotrack,
                        onClick = {
                            selectedAudio = audio
                            showAudioSheet = false
                        }
                    )
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun YoutubeMiniPlayer(
    info: YoutubeVideoInfo?,
    loading: Boolean,
    player: ExoPlayer,
    isPlaying: Boolean,
    buffering: Boolean,
    position: Long,
    duration: Long,
    showControls: Boolean,
    autoQuality: Boolean,
    quality: VideoQualityOption?,
    audio: YoutubeAudioOption?,
    canGoPrevious: Boolean,
    canGoNext: Boolean,
    onToggleControls: () -> Unit,
    onPlayPause: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onQuality: () -> Unit,
    onAudio: () -> Unit,
    onMaximize: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF121212),
        shadowElevation = 10.dp
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setBackgroundColor(android.graphics.Color.BLACK)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (info == null || loading) {
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            val halfWidth = size.width / 2f
                            detectTapGestures(
                                onTap = { onToggleControls() },
                                onDoubleTap = { offset ->
                                    if (offset.x < halfWidth) onSeekBack() else onSeekForward()
                                }
                            )
                        }
                )

                if (showControls && info != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            info.title,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Close, "Close player", tint = Color.White)
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.Center),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(onClick = onPrevious, enabled = canGoPrevious) {
                            Icon(
                                Icons.Default.SkipPrevious,
                                "Previous video",
                                tint = if (canGoPrevious) Color.White else Color.White.copy(alpha = 0.3f)
                            )
                        }
                        IconButton(onClick = onSeekBack) {
                            Icon(Icons.Default.FastRewind, "Back 10 seconds", tint = Color.White)
                        }
                        IconButton(
                            onClick = onPlayPause,
                            modifier = Modifier.size(58.dp)
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                "Play/Pause",
                                tint = Color.White,
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        IconButton(onClick = onSeekForward) {
                            Icon(Icons.Default.FastForward, "Forward 10 seconds", tint = Color.White)
                        }
                        IconButton(onClick = onNext, enabled = canGoNext) {
                            Icon(
                                Icons.Default.SkipNext,
                                "Next video",
                                tint = if (canGoNext) Color.White else Color.White.copy(alpha = 0.3f)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(formatOnlineTime(position), color = Color.White, fontSize = 10.sp)
                        Slider(
                            value = if (duration > 0) position.toFloat() / duration else 0f,
                            onValueChange = { fraction ->
                                player.seekTo((fraction * duration).toLong())
                            },
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = MaterialTheme.colorScheme.primary,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.35f)
                            )
                        )
                        Text(formatOnlineTime(duration), color = Color.White, fontSize = 10.sp)
                    }
                }

                if (loading || buffering) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.48f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Black.copy(alpha = 0.78f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.5.dp
                                )
                                Text(
                                    if (loading) "Loading video…" else "Buffering…",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }

            if (info != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (autoQuality) "Auto" else quality?.label ?: "Quality",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        audio?.label?.substringBefore(" · ") ?: "Audio",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onQuality, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Tune, "Quality", tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = onAudio, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Audiotrack, "Audio track", tint = MaterialTheme.colorScheme.primary)
                    }
                    IconButton(onClick = onMaximize, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Fullscreen, "Open full-screen player", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun YoutubePickerDialog(
    title: String,
    icon: ImageVector,
    subtitle: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Column(modifier = Modifier.navigationBarsPadding()) {
                    Box(
                        modifier = Modifier
                            .padding(top = 10.dp)
                            .size(width = 42.dp, height = 4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f))
                            .align(Alignment.CenterHorizontally)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, "Close")
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    leadingIcon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    leadingIcon,
                    null,
                    tint = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
            }
            if (selected) {
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

private fun qualitySubtitle(quality: VideoQualityOption): String {
    val mode = if (quality.needsMuxing) "Video + audio" else "Ready to play"
    val size = quality.sizeBytes.takeIf { it > 0L }?.let(::formatStreamSize)
    return listOfNotNull(mode, size).joinToString(" • ")
}

private fun audioSubtitle(audio: YoutubeAudioOption): String {
    val language = audio.languageTag?.takeIf { it.isNotBlank() }
    val codec = audio.codec.takeIf { it.isNotBlank() }
    val bitrate = audio.bitrate.takeIf { it > 0 }?.let { "${it / 1000} kbps" }
    return listOfNotNull(language, codec, bitrate).joinToString(" • ").ifBlank { "YouTube audio track" }
}

private fun formatStreamSize(bytes: Long): String {
    return when {
        bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
        bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
        bytes >= 1_000L -> "%.0f KB".format(bytes / 1_000.0)
        else -> "$bytes B"
    }
}