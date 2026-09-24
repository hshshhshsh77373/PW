package dev.sumanth.spd.ui.component

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.Build
import android.util.Rational
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.PictureInPicture
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import android.content.Intent
import dev.sumanth.spd.model.LocalVideo
import dev.sumanth.spd.service.MusicPlayerService
import dev.sumanth.spd.service.WidgetSongListFactory
import dev.sumanth.spd.utils.VideoQualityOption
import dev.sumanth.spd.utils.YoutubeVideoInfo
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Tune
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

private const val VIDEO_PROGRESS_PREFS = "video_progress_prefs"
private const val RESUME_THRESHOLD_MS = 10_000L   // only resume if > 10 s in
private const val FINISH_THRESHOLD = 0.95f        // treat as finished if ≥ 95 %
private const val VIDEO_ANNOTATION_PREFS = "video_annotation_settings"

private fun colorToPreferenceInt(color: Color): Int {
    return android.graphics.Color.argb(
        (color.alpha * 255f).roundToInt().coerceIn(0, 255),
        (color.red * 255f).roundToInt().coerceIn(0, 255),
        (color.green * 255f).roundToInt().coerceIn(0, 255),
        (color.blue * 255f).roundToInt().coerceIn(0, 255)
    )
}

private fun colorFromPreferenceInt(value: Int): Color = Color(value)

private fun loadLaserSettings(
    prefs: android.content.SharedPreferences
): LaserSettings {
    val defaults = LaserSettings()
    return LaserSettings(
        color = colorFromPreferenceInt(
            prefs.getInt("laser_color", colorToPreferenceInt(defaults.color))
        ),
        size = prefs.getFloat("laser_size", defaults.size).coerceIn(4f, 34f),
        opacity = prefs.getFloat("laser_opacity", defaults.opacity).coerceIn(0.1f, 1f),
        tail = prefs.getBoolean("laser_tail", defaults.tail),
        mode = if (prefs.getString("laser_mode", defaults.mode.name) == LaserMode.DOT.name) {
            LaserMode.DOT
        } else {
            LaserMode.TRAIL
        },
        fadeDelayMs = prefs.getLong("laser_fade_ms", defaults.fadeDelayMs).coerceIn(250L, 5_000L),
        clearOnNewStroke = prefs.getBoolean("laser_clear_on_new_stroke", defaults.clearOnNewStroke)
    )
}

private fun saveLaserSettings(
    prefs: android.content.SharedPreferences,
    settings: LaserSettings
) {
    prefs.edit()
        .putInt("laser_color", colorToPreferenceInt(settings.color))
        .putFloat("laser_size", settings.size)
        .putFloat("laser_opacity", settings.opacity)
        .putBoolean("laser_tail", settings.tail)
        .putString("laser_mode", settings.mode.name)
        .putLong("laser_fade_ms", settings.fadeDelayMs)
        .putBoolean("laser_clear_on_new_stroke", settings.clearOnNewStroke)
        .apply()
}

private fun loadDrawingSettings(
    prefs: android.content.SharedPreferences,
    prefix: String,
    defaults: DrawingSettings
): DrawingSettings {
    return DrawingSettings(
        color = colorFromPreferenceInt(
            prefs.getInt("${prefix}_color", colorToPreferenceInt(defaults.color))
        ),
        width = prefs.getFloat("${prefix}_width", defaults.width).coerceIn(2f, 42f),
        opacity = prefs.getFloat("${prefix}_opacity", defaults.opacity).coerceIn(0.1f, 1f)
    )
}

private fun saveDrawingSettings(
    prefs: android.content.SharedPreferences,
    prefix: String,
    settings: DrawingSettings
) {
    prefs.edit()
        .putInt("${prefix}_color", colorToPreferenceInt(settings.color))
        .putFloat("${prefix}_width", settings.width)
        .putFloat("${prefix}_opacity", settings.opacity)
        .apply()
}

private fun loadFastLaserColors(
    prefs: android.content.SharedPreferences
): List<Color> {
    val defaults = listOf(Color(0xFFFF2638), Color(0xFF00E676), Color(0xFF2979FF))
    val stored = prefs.getString("laser_fast_colors", null)
        ?.split(',')
        ?.mapNotNull { it.toIntOrNull()?.let(::colorFromPreferenceInt) }
        ?.take(8)
        .orEmpty()
    return stored.ifEmpty { defaults }
}

private fun saveFastLaserColors(
    prefs: android.content.SharedPreferences,
    colors: List<Color>
) {
    prefs.edit()
        .putString(
            "laser_fast_colors",
            colors.take(8).joinToString(",") { color ->
                colorToPreferenceInt(color).toString()
            }
        )
        .apply()
}

@OptIn(UnstableApi::class)
internal fun createOnlineMediaSource(
    context: Context,
    quality: VideoQualityOption,
    adaptiveDashUri: String? = null,
    adaptiveHlsUri: String? = null
): MediaSource {
    val dataSourceFactory = YoutubePlaybackEngine.dataSourceFactory(context)
    val loadErrorPolicy = DefaultLoadErrorHandlingPolicy(6)

    if (!quality.isAudioOnly && !adaptiveDashUri.isNullOrBlank()) {
        val mediaItem = MediaItem.Builder()
            .setUri(adaptiveDashUri)
            .setMimeType(MimeTypes.APPLICATION_MPD)
            .build()
        return DashMediaSource.Factory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)
            .createMediaSource(mediaItem)
    }

    if (!quality.isAudioOnly && !adaptiveHlsUri.isNullOrBlank()) {
        val mediaItem = MediaItem.Builder()
            .setUri(adaptiveHlsUri)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .build()
        return HlsMediaSource.Factory(dataSourceFactory)
            .setLoadErrorHandlingPolicy(loadErrorPolicy)
            .createMediaSource(mediaItem)
    }

    val mediaSourceFactory = ProgressiveMediaSource.Factory(dataSourceFactory)
        .setLoadErrorHandlingPolicy(loadErrorPolicy)
    val primary = mediaSourceFactory
        .createMediaSource(MediaItem.fromUri(quality.streamUrl))

    if (quality.isAudioOnly || !quality.needsMuxing || quality.audioStreamUrl.isNullOrBlank()) {
        return primary
    }

    val audio = mediaSourceFactory
        .createMediaSource(MediaItem.fromUri(quality.audioStreamUrl))
    return MergingMediaSource(primary, audio)
}

private fun saveVideoProgress(context: Context, filePath: String, positionMs: Long) {
    context.getSharedPreferences(VIDEO_PROGRESS_PREFS, Context.MODE_PRIVATE)
        .edit().putLong(filePath.hashCode().toString(), positionMs).apply()
}

private fun loadVideoProgress(context: Context, filePath: String): Long {
    return context.getSharedPreferences(VIDEO_PROGRESS_PREFS, Context.MODE_PRIVATE)
        .getLong(filePath.hashCode().toString(), 0L)
}

private fun clearVideoProgress(context: Context, filePath: String) {
    context.getSharedPreferences(VIDEO_PROGRESS_PREFS, Context.MODE_PRIVATE)
        .edit().remove(filePath.hashCode().toString()).apply()
}

private fun formatTime(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

private fun formatMmSs(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

private enum class VideoResizeMode(val label: String, val exoMode: Int) {
    FIT("Fit", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    ZOOM("Zoom", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FILL("Stretch", AspectRatioFrameLayout.RESIZE_MODE_FILL),
    FULL_W("Full W", AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH),
    FULL_H("Full H", AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT);
    fun next() = values()[(ordinal + 1) % values().size]
}

@Composable
private fun VerticalSliderOverlay(level: Float, icon: ImageVector, tint: Color, label: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .width(56.dp)
            .height(220.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(horizontal = 10.dp, vertical = 14.dp)
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .width(6.dp)
                .weight(1f)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.2f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(level.coerceIn(0f, 1f))
                    .align(Alignment.BottomCenter)
                    .clip(RoundedCornerShape(3.dp))
                    .background(tint)
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SeekOverlay(deltaMs: Long, previewMs: Long, totalMs: Long) {
    val isForward = deltaMs >= 0
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black.copy(alpha = 0.78f))
            .padding(horizontal = 28.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (isForward) Icons.Default.FastForward else Icons.Default.FastRewind,
                    null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "${if (isForward) "+" else "-"}${formatTime(abs(deltaMs))}",
                    color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                formatTime(previewMs.coerceAtLeast(0)),
                color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
            )
            if (totalMs > 0) {
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .width(160.dp).height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White.copy(alpha = 0.25f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth((previewMs.coerceAtLeast(0).toFloat() / totalMs).coerceIn(0f, 1f))
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
    }
}

@Composable
private fun DoubleTapFeedback(isForward: Boolean) {
    Box(
        modifier = Modifier
            .size(90.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.2f)),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                if (isForward) Icons.Default.FastForward else Icons.Default.FastRewind,
                null, tint = Color.White, modifier = Modifier.size(30.dp)
            )
            Text(
                if (isForward) "+10s" else "-10s",
                color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun SleepTimerDialog(
    isActive: Boolean,
    remainingMs: Long,
    onSet: (minutes: Int) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1C1C2E),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Timer, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("Sleep Timer", color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column {
                if (isActive) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f))
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "Pausing in",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 13.sp
                            )
                            Text(
                                formatMmSs(remainingMs),
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 36.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFE53935).copy(alpha = 0.15f))
                            .clickable(onClick = onCancel)
                            .padding(12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Cancel Timer", color = Color(0xFFEF5350), fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Text(
                        "Auto-pause playback after:",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    val presets = listOf(5, 10, 15, 20, 30, 45, 60, 90)
                    val rows = presets.chunked(4)
                    rows.forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            row.forEach { min ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
                                        .clickable { onSet(min); onDismiss() }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "${min}m",
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isActive) "Keep" else "Cancel", color = Color.White.copy(alpha = 0.6f))
            }
        }
    )
}

@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    video: LocalVideo,
    playlist: List<LocalVideo> = emptyList(),
    startIndex: Int = 0,
    onDismiss: () -> Unit,
    externalPlayer: ExoPlayer? = null,
    manageMediaSource: Boolean = true,
    onlineInfo: YoutubeVideoInfo? = null,
    onlineQuality: VideoQualityOption? = null,
    onlineAutoQuality: Boolean = false,
    onlineAudioUrl: String? = null,
    onOnlineAudioStarted: (() -> Unit)? = null,
    onOnlineQualityClick: (() -> Unit)? = null,
    onOnlineAudioClick: (() -> Unit)? = null,
    onlinePlaylistSize: Int = 0,
    onlineIndex: Int = 0,
    onOnlinePrevious: (() -> Unit)? = null,
    onOnlineNext: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ownsPlayer = externalPlayer == null
    val annotationPrefs = remember(context) {
        context.getSharedPreferences(VIDEO_ANNOTATION_PREFS, Context.MODE_PRIVATE)
    }

    var currentIndex by remember { mutableStateOf(startIndex) }
    val currentVideo = if (playlist.isNotEmpty()) playlist[currentIndex] else video

    val exoPlayer = remember(externalPlayer) {
        externalPlayer ?: ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    val previousOrientation = remember {
        (context as? Activity)?.requestedOrientation
            ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    // ── Resume banner (declared here so LaunchedEffect below can set them) ───
    var resumePositionMs by remember { mutableLongStateOf(0L) }
    var showResumeBanner by remember { mutableStateOf(false) }

    LaunchedEffect(
        currentVideo.filePath,
        onlineQuality?.streamUrl,
        onlineQuality?.audioStreamUrl,
        manageMediaSource
    ) {
        if (manageMediaSource) {
            if (onlineQuality != null) {
                exoPlayer.setMediaSource(createOnlineMediaSource(context, onlineQuality))
            } else {
                exoPlayer.setMediaItem(MediaItem.fromUri(currentVideo.filePath))
            }
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
        }

        // Check for a previously saved position
        val saved = loadVideoProgress(context, currentVideo.filePath)
        if (saved >= RESUME_THRESHOLD_MS) {
            resumePositionMs = saved
            showResumeBanner = true
        } else {
            resumePositionMs = 0L
            showResumeBanner = false
        }
    }

    // ── Force landscape by default ────────────────────────────────────────────
    LaunchedEffect(Unit) {
        (context as? Activity)?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }

    DisposableEffect(Unit) {
        onDispose {
            // Save current position before releasing (skip if near the end)
            val pos = exoPlayer.currentPosition
            val dur = exoPlayer.duration
            if (pos >= RESUME_THRESHOLD_MS && dur > 0 && pos.toFloat() / dur < FINISH_THRESHOLD) {
                saveVideoProgress(context, currentVideo.filePath, pos)
            } else if (dur > 0 && pos.toFloat() / dur >= FINISH_THRESHOLD) {
                clearVideoProgress(context, currentVideo.filePath)
            }
            if (ownsPlayer) exoPlayer.release()
            (context as? Activity)?.requestedOrientation = previousOrientation
        }
    }

    // ── Playback state ───────────────────────────────────────────────────────
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var showControls by remember { mutableStateOf(true) }
    var isLandscape by remember { mutableStateOf(true) }
    var playbackSpeed by remember { mutableFloatStateOf(1f) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var prevVolumeLevel by remember { mutableFloatStateOf(0.5f) }
    var seeking by remember { mutableStateOf(false) }
    var seekSliderFrac by remember { mutableFloatStateOf(0f) }
    var repeatOne by remember { mutableStateOf(false) }

    // ── Resize ───────────────────────────────────────────────────────────────
    var resizeMode by remember { mutableStateOf(VideoResizeMode.FIT) }
    val playerViewRef = remember { mutableStateOf<PlayerView?>(null) }

    // ── Volume & Brightness ──────────────────────────────────────────────────
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVol = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }
    var volumeLevel by remember {
        mutableFloatStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol)
    }
    var brightnessLevel by remember {
        mutableFloatStateOf(
            (context as? Activity)?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
        )
    }
    var showVolumeSlider by remember { mutableStateOf(false) }
    var showBrightnessSlider by remember { mutableStateOf(false) }

    // ── Seek overlay ─────────────────────────────────────────────────────────
    var showSeekOverlay by remember { mutableStateOf(false) }
    var seekDeltaMs by remember { mutableLongStateOf(0L) }
    var seekPreviewMs by remember { mutableLongStateOf(0L) }

    // ── Double-tap feedback ──────────────────────────────────────────────────
    var showDtLeft by remember { mutableStateOf(false) }
    var showDtRight by remember { mutableStateOf(false) }

    // ── Tap tracking for double-tap detection ─────────────────────────────────
    var lastTapMs by remember { mutableLongStateOf(0L) }
    var lastTapX by remember { mutableFloatStateOf(0f) }

    // ── Lock ─────────────────────────────────────────────────────────────────
    var isLocked by remember { mutableStateOf(false) }
    var showUnlockHint by remember { mutableStateOf(false) }

    // ── Sleep timer ───────────────────────────────────────────────────────────
    var sleepTimerEndMs by remember { mutableLongStateOf(0L) }
    var sleepTimerRemainingMs by remember { mutableLongStateOf(0L) }
    var showSleepDialog by remember { mutableStateOf(false) }

    // ── Speed options (0.25× → 4×) ───────────────────────────────────────────
    val speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 3.5f, 4f)
    var showSpeedInputDialog by remember { mutableStateOf(false) }
    var speedInputText by remember { mutableStateOf("") }

    // ── Annotation overlay ────────────────────────────────────────────────────
    val hostView = LocalView.current
    KeepScreenOnWhilePlaying(
        keepScreenOn = isPlaying || (isBuffering && exoPlayer.playWhenReady)
    )
    var annotationFloatingVisible by remember { mutableStateOf(false) }
    var annotationToolbarExpanded by remember { mutableStateOf(false) }
    var annotationFloatingX by remember { mutableFloatStateOf(26f) }
    var annotationFloatingY by remember { mutableFloatStateOf(180f) }
    var annotationToolbarX by remember { mutableFloatStateOf(0f) }
    var annotationToolbarY by remember { mutableFloatStateOf(0f) }
    var annotationTool by remember { mutableStateOf(AnnotationTool.LASER) }
    var laserSettings by remember(annotationPrefs) {
        mutableStateOf(loadLaserSettings(annotationPrefs))
    }
    var penSettings by remember(annotationPrefs) {
        mutableStateOf(loadDrawingSettings(annotationPrefs, "pen", DrawingSettings()))
    }
    var highlighterSettings by remember(annotationPrefs) {
        mutableStateOf(
            loadDrawingSettings(
                annotationPrefs,
                "highlighter",
                DrawingSettings(color = Color(0xFFFFD54F), width = 14f, opacity = 0.42f)
            )
        )
    }
    var stylusIndicator by remember { mutableStateOf(StylusIndicator.WAITING) }
    var dropperArmed by remember { mutableStateOf(false) }
    var fastLaserColors by remember(annotationPrefs) {
        mutableStateOf(loadFastLaserColors(annotationPrefs))
    }
    var annotationPanelBounds by remember { mutableStateOf<Rect?>(null) }
    val latestAnnotationPanelBounds = rememberUpdatedState(annotationPanelBounds)
    val stylusViewRef = remember { mutableStateOf<StylusAnnotationView?>(null) }

    // ── Polling loop ─────────────────────────────────────────────────────────
    LaunchedEffect(exoPlayer) {
        var saveTickMs = 0L
        while (true) {
            delay(250)
            isPlaying = exoPlayer.isPlaying
            isBuffering = exoPlayer.playbackState == Player.STATE_BUFFERING
            if (!seeking) {
                position = exoPlayer.currentPosition
                if (exoPlayer.duration > 0) seekSliderFrac = position.toFloat() / exoPlayer.duration
            }
            duration = exoPlayer.duration.coerceAtLeast(0L)

            // Auto-save every 5 s while playing
            val now = System.currentTimeMillis()
            if (isPlaying && now - saveTickMs >= 5_000L) {
                saveTickMs = now
                val pos = exoPlayer.currentPosition
                val dur = exoPlayer.duration
                if (pos >= RESUME_THRESHOLD_MS && dur > 0) {
                    if (pos.toFloat() / dur >= FINISH_THRESHOLD) {
                        clearVideoProgress(context, currentVideo.filePath)
                    } else {
                        saveVideoProgress(context, currentVideo.filePath, pos)
                    }
                }
            }
        }
    }

    // ── Auto-hide controls ────────────────────────────────────────────────────
    LaunchedEffect(showControls, isPlaying) {
        if (showControls && isPlaying) {
            delay(4000)
            showControls = false
        }
    }

    // ── Resize mode → PlayerView ──────────────────────────────────────────────
    LaunchedEffect(resizeMode) { playerViewRef.value?.resizeMode = resizeMode.exoMode }

    // ── Repeat mode → ExoPlayer ───────────────────────────────────────────────
    LaunchedEffect(repeatOne) {
        exoPlayer.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    // ── Resume banner auto-dismiss (5 s) ─────────────────────────────────────
    LaunchedEffect(showResumeBanner) {
        if (showResumeBanner) {
            delay(5_000)
            showResumeBanner = false
        }
    }

    // ── Sleep timer countdown ─────────────────────────────────────────────────
    LaunchedEffect(sleepTimerEndMs) {
        if (sleepTimerEndMs > 0L) {
            while (true) {
                val rem = sleepTimerEndMs - System.currentTimeMillis()
                if (rem <= 0) {
                    exoPlayer.pause()
                    isPlaying = false
                    sleepTimerEndMs = 0L
                    sleepTimerRemainingMs = 0L
                    break
                }
                sleepTimerRemainingMs = rem
                delay(500)
            }
        }
    }

    // ── Main Dialog ───────────────────────────────────────────────────────────
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(isLocked, showSpeedMenu) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)

                        // The native StylusAnnotationView performs the strict
                        // MotionEvent tool-type check and consumes stylus input.
                        // Keep the Compose dispatcher out of that stream so a
                        // stylus can never seek, pause, or change volume.
                        if (down.type == PointerType.Stylus) {
                            var stylusDown = true
                            while (stylusDown) {
                                val event = awaitPointerEvent()
                                stylusDown = event.changes.firstOrNull { it.id == down.id }?.pressed ?: false
                            }
                            return@awaitEachGesture
                        }

                        // Only the open annotation settings panel is finger-modal.
                        // Taps outside it retain the normal video-player behavior.
                        if (latestAnnotationPanelBounds.value?.contains(down.position) == true) {
                            var stillDown = true
                            while (stillDown) {
                                val event = awaitPointerEvent()
                                stillDown = event.changes.any { it.pressed }
                            }
                            return@awaitEachGesture
                        }

                        // When locked: drain events without consuming so child views handle them
                        if (isLocked) {
                            var stillDown = true
                            while (stillDown) {
                                val ev = awaitPointerEvent()
                                stillDown = ev.changes.firstOrNull { it.id == down.id }?.pressed ?: false
                            }
                            return@awaitEachGesture
                        }

                        // When speed menu is open: let child elements handle events, skip seek/gesture
                        if (showSpeedMenu) {
                            var stillDown = true
                            while (stillDown) {
                                val ev = awaitPointerEvent()
                                stillDown = ev.changes.firstOrNull { it.id == down.id }?.pressed ?: false
                            }
                            return@awaitEachGesture
                        }

                        val startX = down.position.x
                        val startY = down.position.y
                        val touchDownMs = System.currentTimeMillis()
                        val posAtStart = position
                        var prevY = startY
                        var gestureType = 0          // 0=undecided 1=seek 2=vol/brightness
                        var isRightZone = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break

                            if (!change.pressed) {
                                val elapsed = System.currentTimeMillis() - touchDownMs
                                when (gestureType) {
                                    0 -> if (elapsed < 350) {
                                        val now = System.currentTimeMillis()
                                        if (now - lastTapMs < 380 && abs(startX - lastTapX) < 120f) {
                                            // Double tap
                                            if (startX < size.width / 2) {
                                                exoPlayer.seekTo((exoPlayer.currentPosition - 10_000).coerceAtLeast(0))
                                                showDtLeft = true
                                                scope.launch { delay(650); showDtLeft = false }
                                            } else {
                                                exoPlayer.seekTo((exoPlayer.currentPosition + 10_000).coerceAtMost(exoPlayer.duration))
                                                showDtRight = true
                                                scope.launch { delay(650); showDtRight = false }
                                            }
                                            lastTapMs = 0L
                                            showControls = true
                                        } else {
                                            lastTapMs = now
                                            lastTapX = startX
                                            scope.launch {
                                                delay(390)
                                                if (lastTapMs > 0) {
                                                    showControls = !showControls
                                                    lastTapMs = 0L
                                                }
                                            }
                                        }
                                    }
                                    1 -> {
                                        exoPlayer.seekTo(seekPreviewMs.coerceIn(0, duration))
                                        position = seekPreviewMs.coerceIn(0, duration)
                                        seeking = false
                                        scope.launch { delay(600); showSeekOverlay = false }
                                    }
                                    2 -> scope.launch {
                                        delay(1800)
                                        showVolumeSlider = false
                                        showBrightnessSlider = false
                                    }
                                }
                                break
                            }

                            val dx = change.position.x - startX
                            val dy = change.position.y - startY

                            if (gestureType == 0 &&
                                (abs(dx) > viewConfiguration.touchSlop || abs(dy) > viewConfiguration.touchSlop)
                            ) {
                                gestureType = if (abs(dx) > abs(dy)) 1 else 2
                                isRightZone = startX > size.width * 0.5f
                                if (gestureType == 1) { seeking = true; seekPreviewMs = posAtStart }
                            }

                            when (gestureType) {
                                1 -> {
                                    val span = if (duration > 0) duration.coerceAtMost(180_000L) else 60_000L
                                    val delta = (dx / size.width.toFloat() * span).toLong()
                                    seekDeltaMs = delta
                                    seekPreviewMs = (posAtStart + delta).coerceIn(0, duration)
                                    showSeekOverlay = true
                                    change.consume()
                                }
                                2 -> {
                                    val incr = -(change.position.y - prevY) / (size.height * 0.65f)
                                    prevY = change.position.y
                                    if (isRightZone) {
                                        volumeLevel = (volumeLevel + incr).coerceIn(0f, 1f)
                                        audioManager.setStreamVolume(
                                            AudioManager.STREAM_MUSIC,
                                            (volumeLevel * maxVol).roundToInt(), 0
                                        )
                                        showVolumeSlider = true
                                    } else {
                                        brightnessLevel = (brightnessLevel + incr).coerceIn(0.01f, 1f)
                                        (context as? Activity)?.window?.let { win ->
                                            val lp = win.attributes
                                            lp.screenBrightness = brightnessLevel
                                            win.attributes = lp
                                        }
                                        showBrightnessSlider = true
                                    }
                                    change.consume()
                                }
                            }
                        }
                    }
                }
        ) {
            // ── Video surface ────────────────────────────────────────────────
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = false
                        setBackgroundColor(android.graphics.Color.BLACK)
                        this.resizeMode = VideoResizeMode.FIT.exoMode
                    }.also { playerViewRef.value = it }
                },
                modifier = Modifier.fillMaxSize()
            )

            // Native Android canvas/input layer. It consumes only
            // MotionEvent.TOOL_TYPE_STYLUS; fingers return false and remain
            // available to the player gesture layer below.
            AndroidView(
                factory = { ctx ->
                    StylusAnnotationView(ctx).also { view ->
                        stylusViewRef.value = view
                    }
                },
                update = { view ->
                    view.annotationEnabled = annotationFloatingVisible
                    view.selectedTool = annotationTool
                    view.laserSettings = laserSettings
                    view.penSettings = penSettings
                    view.highlighterSettings = highlighterSettings
                    view.dropperArmed = dropperArmed
                    view.onStylusIndicatorChanged = { indicator ->
                        stylusIndicator = indicator
                    }
                    view.onDropperSampleRequested = { x, y ->
                        sampleAnnotationColor(hostView, Offset(x, y))?.let { sampled ->
                            laserSettings = laserSettings.copy(color = sampled)
                        }
                        dropperArmed = false
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            if (onlineInfo != null && isBuffering) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f)),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.Black.copy(alpha = 0.78f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp
                            )
                            Text(
                                "Buffering…",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // ── Volume overlay (right) ───────────────────────────────────────
            AnimatedVisibility(
                visible = showVolumeSlider, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 14.dp)
            ) {
                VerticalSliderOverlay(
                    level = volumeLevel,
                    icon = if (volumeLevel < 0.01f) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                    tint = MaterialTheme.colorScheme.primary,
                    label = "${(volumeLevel * 100).roundToInt()}%"
                )
            }

            // ── Brightness overlay (left) ────────────────────────────────────
            AnimatedVisibility(
                visible = showBrightnessSlider, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 14.dp)
            ) {
                VerticalSliderOverlay(
                    level = brightnessLevel,
                    icon = Icons.Default.BrightnessMedium,
                    tint = Color(0xFFFFD700),
                    label = "${(brightnessLevel * 100).roundToInt()}%"
                )
            }

            // ── Seek overlay (centre) ────────────────────────────────────────
            AnimatedVisibility(
                visible = showSeekOverlay, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.Center)
            ) {
                SeekOverlay(deltaMs = seekDeltaMs, previewMs = seekPreviewMs, totalMs = duration)
            }

            // ── Double-tap left feedback ─────────────────────────────────────
            AnimatedVisibility(
                visible = showDtLeft,
                enter = fadeIn() + scaleIn(initialScale = 0.7f),
                exit = fadeOut() + scaleOut(targetScale = 1.1f),
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 56.dp)
            ) {
                DoubleTapFeedback(isForward = false)
            }

            // ── Double-tap right feedback ────────────────────────────────────
            AnimatedVisibility(
                visible = showDtRight,
                enter = fadeIn() + scaleIn(initialScale = 0.7f),
                exit = fadeOut() + scaleOut(targetScale = 1.1f),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 56.dp)
            ) {
                DoubleTapFeedback(isForward = true)
            }

            // ── Speed slider overlay (full-screen, dismiss by tapping outside) ──
            AnimatedVisibility(
                visible = showSpeedMenu,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { showSpeedMenu = false }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.Center)
                            .background(Color.Black.copy(alpha = 0.88f))
                            .clickable { /* consume — prevent scrim dismiss */ }
                            .pointerInput(Unit) { detectTapGestures { } }
                            .padding(horizontal = 16.dp, vertical = 18.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            // Speed label + clickable pencil for manual entry
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${"%.2f".format(playbackSpeed)}x",
                                    color = Color.White,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.15f))
                                        .clickable {
                                            speedInputText = "%.2f".format(playbackSpeed)
                                            showSpeedInputDialog = true
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Edit, null,
                                        tint = Color.White,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))

                            // −  slider  +  reset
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
                                            val idx = speeds.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.001f }
                                            val cur = if (idx >= 0) idx else speeds.indexOfFirst { it >= playbackSpeed }.coerceAtLeast(1)
                                            if (cur > 0) {
                                                playbackSpeed = speeds[cur - 1]
                                                exoPlayer.playbackParameters = PlaybackParameters(speeds[cur - 1])
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("−", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                }

                                Spacer(Modifier.width(6.dp))

                                Slider(
                                    value = run {
                                        val idx = speeds.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.001f }
                                        if (idx >= 0) idx.toFloat()
                                        else speeds.indexOfFirst { it >= playbackSpeed }.coerceAtLeast(0).toFloat()
                                    },
                                    onValueChange = { v ->
                                        val i = v.roundToInt().coerceIn(speeds.indices)
                                        playbackSpeed = speeds[i]
                                        exoPlayer.playbackParameters = PlaybackParameters(speeds[i])
                                    },
                                    valueRange = 0f..(speeds.size - 1).toFloat(),
                                    steps = speeds.size - 2,
                                    modifier = Modifier.weight(1f),
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color(0xFF2196F3),
                                        inactiveTrackColor = Color.White.copy(0.30f),
                                        activeTickColor = Color.White.copy(0.0f),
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
                                            val idx = speeds.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.001f }
                                            val cur = if (idx >= 0) idx else speeds.indexOfLast { it <= playbackSpeed }.coerceAtLeast(0)
                                            if (cur < speeds.size - 1) {
                                                playbackSpeed = speeds[cur + 1]
                                                exoPlayer.playbackParameters = PlaybackParameters(speeds[cur + 1])
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("+", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                }

                                Spacer(Modifier.width(6.dp))

                                // Reset to 1× button
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.13f))
                                        .clickable {
                                            playbackSpeed = 1f
                                            exoPlayer.playbackParameters = PlaybackParameters(1f)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Refresh, null,
                                        tint = Color.White,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }

                            Spacer(Modifier.height(4.dp))

                            // All speed labels — current one highlighted in SpotifyGreen
                            val speedLabels = listOf(".25",".5",".75","1","1.25","1.5","1.75","2","2.5","3","3.5","4")
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 44.dp, end = 88.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                speeds.forEachIndexed { i, speed ->
                                    val isSelected = kotlin.math.abs(speed - playbackSpeed) < 0.001f
                                    Text(
                                        speedLabels[i],
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(0.42f),
                                        fontSize = if (isSelected) 10.sp else 8.sp,
                                        fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ── LOCKED SCREEN ────────────────────────────────────────────────
            AnimatedVisibility(
                visible = isLocked, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 36.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.65f))
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = {
                                        showUnlockHint = true
                                        scope.launch { delay(1500); showUnlockHint = false }
                                    },
                                    onLongPress = {
                                        isLocked = false
                                        showControls = true
                                        showUnlockHint = false
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = "Locked – long press to unlock",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    AnimatedVisibility(visible = showUnlockHint, enter = fadeIn(), exit = fadeOut()) {
                        Text(
                            "Long press to\nunlock",
                            color = Color.White,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }

            // ── CONTROLS OVERLAY (only when not locked) ──────────────────────
            AnimatedVisibility(
                visible = showControls && !isLocked,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // top gradient
                    Box(
                        modifier = Modifier
                            .fillMaxWidth().height(150.dp)
                            .background(Brush.verticalGradient(listOf(Color.Black.copy(0.9f), Color.Transparent)))
                            .align(Alignment.TopCenter)
                    )
                    // bottom gradient
                    Box(
                        modifier = Modifier
                            .fillMaxWidth().height(200.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.93f))))
                            .align(Alignment.BottomCenter)
                    )

                    // ── RESUME BANNER ─────────────────────────────────────────
                    AnimatedVisibility(
                        visible = showResumeBanner,
                        enter = fadeIn() + scaleIn(initialScale = 0.9f),
                        exit = fadeOut() + scaleOut(targetScale = 0.9f),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(bottom = 80.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50.dp))
                                .background(Color(0xFF1A1A2E).copy(alpha = 0.92f))
                                .clickable {
                                    exoPlayer.seekTo(resumePositionMs)
                                    showResumeBanner = false
                                }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    "Resume from ${formatTime(resumePositionMs)}",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "Tap to continue · dismiss to restart",
                                    color = Color.White.copy(alpha = 0.5f),
                                    fontSize = 11.sp
                                )
                            }
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Dismiss",
                                tint = Color.White.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { showResumeBanner = false }
                            )
                        }
                    }

                    // ── TOP BAR ──────────────────────────────────────────────
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 2.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Close
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, "Close", tint = Color.White)
                        }

                        // Title
                        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(
                                currentVideo.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            if (currentVideo.channelName.isNotBlank()) {
                                Text(currentVideo.channelName,
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }

                        // Annotation trigger — the transparent floating pencil
                        // appears only after this button is tapped.
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = {
                                annotationFloatingVisible = !annotationFloatingVisible
                                if (!annotationFloatingVisible) annotationToolbarExpanded = false
                            }) {
                                Icon(
                                    Icons.Default.Edit,
                                    "Annotation tools",
                                    tint = if (annotationFloatingVisible) Color(0xFFFF8490) else Color.White
                                )
                            }
                            Text(
                                "Notes",
                                color = if (annotationFloatingVisible) Color(0xFFFF8490) else Color.White.copy(0.5f),
                                fontSize = 9.sp
                            )
                        }

                        if (onlineInfo != null && onOnlineQualityClick != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                IconButton(onClick = onOnlineQualityClick) {
                                    Icon(
                                        Icons.Default.Tune,
                                        "Video quality",
                                        tint = Color.White
                                    )
                                }
                                Text(
                                    if (onlineAutoQuality) "Auto"
                                    else onlineQuality?.label?.substringBefore(" · ") ?: "Quality",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        if (onlineInfo != null && onOnlineAudioClick != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                IconButton(onClick = onOnlineAudioClick) {
                                    Icon(
                                        Icons.Default.Audiotrack,
                                        "Audio track",
                                        tint = Color.White
                                    )
                                }
                                Text(
                                    onlineQuality?.audioLanguageId?.let { id ->
                                        onlineInfo.audioOptions.firstOrNull { it.id == id }?.label
                                    }?.substringBefore(" · ") ?: "Audio",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 9.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Lock
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = {
                                isLocked = true
                                showControls = false
                            }) {
                                Icon(Icons.Default.LockOpen, "Lock screen", tint = Color.White)
                            }
                            Text("Lock", color = Color.White.copy(0.5f), fontSize = 9.sp)
                        }

                        // Sleep timer
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = { showSleepDialog = true }) {
                                Icon(
                                    Icons.Default.Timer,
                                    "Sleep Timer",
                                    tint = if (sleepTimerEndMs > 0) MaterialTheme.colorScheme.primary else Color.White
                                )
                            }
                            Text(
                                if (sleepTimerEndMs > 0) formatMmSs(sleepTimerRemainingMs) else "Sleep",
                                color = if (sleepTimerEndMs > 0) MaterialTheme.colorScheme.primary else Color.White.copy(0.5f),
                                fontSize = 9.sp,
                                fontWeight = if (sleepTimerEndMs > 0) FontWeight.Bold else FontWeight.Normal
                            )
                        }

                        // Resize mode
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = { resizeMode = resizeMode.next() }) {
                                Icon(Icons.Default.AspectRatio, "Resize", tint = Color.White)
                            }
                            Text(resizeMode.label, color = MaterialTheme.colorScheme.primary, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                        }

                        // Mute
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = {
                                isMuted = !isMuted
                                if (isMuted) {
                                    prevVolumeLevel = volumeLevel.coerceAtLeast(0.05f)
                                    volumeLevel = 0f
                                } else {
                                    volumeLevel = prevVolumeLevel
                                }
                                audioManager.setStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    (volumeLevel * maxVol).roundToInt(), 0
                                )
                            }) {
                                Icon(
                                    if (isMuted) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                    "Mute",
                                    tint = if (isMuted) Color(0xFFFF5252) else Color.White
                                )
                            }
                            Text(
                                if (isMuted) "Muted" else "Mute",
                                color = if (isMuted) Color(0xFFFF5252) else Color.White.copy(0.5f),
                                fontSize = 9.sp,
                                fontWeight = if (isMuted) FontWeight.Bold else FontWeight.Normal
                            )
                        }

                        // Speed (opens slider overlay)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = { showSpeedMenu = !showSpeedMenu }) {
                                Icon(Icons.Default.Speed, "Speed", tint = Color.White)
                            }
                            Text(
                                if (playbackSpeed == 1f) "1×" else "${playbackSpeed}×",
                                color = if (playbackSpeed != 1f) MaterialTheme.colorScheme.primary else Color.White.copy(0.5f),
                                fontSize = 9.sp,
                                fontWeight = if (playbackSpeed != 1f) FontWeight.Bold else FontWeight.Normal
                            )
                        }

                        // Orientation toggle (portrait ↔ landscape)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = {
                                isLandscape = !isLandscape
                                (context as? Activity)?.requestedOrientation =
                                    if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                    else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            }) {
                                Icon(
                                    imageVector = Icons.Default.ScreenRotation,
                                    contentDescription = if (isLandscape) "Switch to portrait" else "Switch to landscape",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Text(
                                if (isLandscape) "Land." else "Port.",
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        // PiP button
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    val activity = context as? Activity
                                    val pipParams = PictureInPictureParams.Builder()
                                        .setAspectRatio(Rational(16, 9))
                                        .build()
                                    activity?.setPictureInPictureParams(pipParams)
                                    activity?.enterPictureInPictureMode(pipParams)
                                }
                            }) {
                                Icon(
                                    imageVector = Icons.Default.PictureInPicture,
                                    contentDescription = "Picture in Picture",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Text("PiP", color = Color.White.copy(0.5f), fontSize = 9.sp)
                        }

                        // Audio-only background button
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = {
                                val videoPath = onlineAudioUrl?.takeIf { it.isNotBlank() }
                                    ?: currentVideo.filePath
                                val videoTitle = currentVideo.title
                                val videoArtist = currentVideo.channelName.ifBlank { "YouTube" }
                                val currentPos = exoPlayer.currentPosition
                                val dur = exoPlayer.duration.coerceAtLeast(0L)

                                val songJson = JSONObject().apply {
                                    put("filePath", videoPath)
                                    put("title", videoTitle)
                                    put("artist", videoArtist)
                                    put("duration", dur)
                                }
                                val jsonArr = JSONArray().apply { put(songJson) }
                                context.getSharedPreferences(
                                    WidgetSongListFactory.PREFS_NAME, Context.MODE_PRIVATE
                                ).edit().putString(WidgetSongListFactory.KEY_SONGS_JSON, jsonArr.toString()).apply()

                                val playIntent = Intent(context, MusicPlayerService::class.java).apply {
                                    action = MusicPlayerService.ACTION_PLAY_SONG_INDEX
                                    putExtra(MusicPlayerService.EXTRA_SONG_INDEX, 0)
                                    putExtra(MusicPlayerService.EXTRA_START_POSITION_MS, currentPos)
                                }
                                context.startService(playIntent)

                                if (onlineInfo != null) {
                                    onOnlineAudioStarted?.invoke() ?: onDismiss()
                                } else {
                                    onDismiss()
                                }
                            }) {
                                Icon(
                                    imageVector = Icons.Default.Headset,
                                    contentDescription = "Audio only",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Text("Audio", color = Color.White.copy(0.5f), fontSize = 9.sp)
                        }
                    }

                    // ── CENTERED PLAYBACK CONTROLS ───────────────────────────
                    // Keep the complete playback row in the visual centre of
                    // the landscape player instead of anchoring it above the
                    // seek bar at the bottom.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.Center)
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Repeat toggle
                        IconButton(onClick = { repeatOne = !repeatOne }) {
                            Icon(
                                if (repeatOne) Icons.Default.RepeatOne else Icons.Default.Repeat,
                                "Repeat",
                                tint = if (repeatOne) MaterialTheme.colorScheme.primary else Color.White.copy(0.5f),
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        if (playlist.size > 1 || onlinePlaylistSize > 1) {
                            IconButton(
                                onClick = {
                                    if (onlinePlaylistSize > 1) {
                                        onOnlinePrevious?.invoke()
                                    } else if (currentIndex > 0) {
                                        currentIndex--
                                    }
                                },
                                enabled = if (onlinePlaylistSize > 1) {
                                    onlineIndex > 0
                                } else {
                                    currentIndex > 0
                                }
                            ) {
                                Icon(
                                    Icons.Default.SkipPrevious, "Previous",
                                    tint = if (if (onlinePlaylistSize > 1) onlineIndex > 0 else currentIndex > 0)
                                        Color.White else Color.White.copy(0.3f),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        IconButton(onClick = {
                            exoPlayer.seekTo((exoPlayer.currentPosition - 10_000).coerceAtLeast(0))
                        }) {
                            Icon(Icons.Default.FastRewind, "−10s",
                                tint = Color.White, modifier = Modifier.size(30.dp))
                        }

                        Box(
                            modifier = Modifier
                                .size(68.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable {
                                    if (exoPlayer.isPlaying) exoPlayer.pause()
                                    else exoPlayer.play()
                                    isPlaying = !isPlaying
                                    showControls = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                "Play/Pause", tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(34.dp)
                            )
                        }

                        IconButton(onClick = {
                            exoPlayer.seekTo((exoPlayer.currentPosition + 10_000).coerceAtMost(exoPlayer.duration))
                        }) {
                            Icon(Icons.Default.FastForward, "+10s",
                                tint = Color.White, modifier = Modifier.size(30.dp))
                        }

                        if (playlist.size > 1 || onlinePlaylistSize > 1) {
                            IconButton(
                                onClick = {
                                    if (onlinePlaylistSize > 1) {
                                        onOnlineNext?.invoke()
                                    } else if (currentIndex < playlist.size - 1) {
                                        currentIndex++
                                    }
                                },
                                enabled = if (onlinePlaylistSize > 1) {
                                    onlineIndex < onlinePlaylistSize - 1
                                } else {
                                    currentIndex < playlist.size - 1
                                }
                            ) {
                                Icon(
                                    Icons.Default.SkipNext, "Next",
                                    tint = if (if (onlinePlaylistSize > 1) onlineIndex < onlinePlaylistSize - 1
                                    else currentIndex < playlist.size - 1)
                                        Color.White else Color.White.copy(0.3f),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        // Playlist counter or empty spacer for symmetry with repeat
                        Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                            if (playlist.size > 1 || onlinePlaylistSize > 1) {
                                Text(
                                    if (onlinePlaylistSize > 1) {
                                        "${onlineIndex + 1}/$onlinePlaylistSize"
                                    } else {
                                        "${currentIndex + 1}/${playlist.size}"
                                    },
                                    color = Color.White.copy(0.55f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    // ── BOTTOM SEEK BAR ──────────────────────────────────────
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        // Seek bar
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                formatTime(if (showSeekOverlay) seekPreviewMs.coerceAtLeast(0) else position),
                                color = if (showSeekOverlay) MaterialTheme.colorScheme.primary else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (showSeekOverlay) FontWeight.Bold else FontWeight.Normal
                            )
                            Slider(
                                value = if (duration > 0)
                                    (if (showSeekOverlay) seekPreviewMs.coerceAtLeast(0) else position).toFloat() / duration
                                else 0f,
                                onValueChange = { frac ->
                                    seeking = true
                                    seekSliderFrac = frac
                                    position = (frac * duration).toLong()
                                },
                                onValueChangeFinished = {
                                    exoPlayer.seekTo((seekSliderFrac * duration).toLong())
                                    seeking = false
                                },
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = Color.White.copy(0.3f)
                                )
                            )
                            Text(formatTime(duration), color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }

            AnnotationOverlayUi(
                floatingVisible = annotationFloatingVisible,
                toolbarExpanded = annotationToolbarExpanded,
                floatingX = annotationFloatingX,
                floatingY = annotationFloatingY,
                onFloatingPositionChange = { x, y ->
                    annotationFloatingX = x.coerceAtLeast(8f)
                    annotationFloatingY = y.coerceAtLeast(8f)
                },
                onFloatingTap = { annotationToolbarExpanded = true },
                toolbarX = annotationToolbarX,
                toolbarY = annotationToolbarY,
                onToolbarPositionChange = { x, y ->
                    annotationToolbarX = x
                    annotationToolbarY = y
                },
                onClose = { annotationToolbarExpanded = false },
                onPanelBoundsChange = { annotationPanelBounds = it },
                stylusIndicator = stylusIndicator,
                selectedTool = annotationTool,
                onToolSelected = { annotationTool = it },
                laserSettings = laserSettings,
                onLaserSettingsChange = {
                    laserSettings = it
                    saveLaserSettings(annotationPrefs, it)
                },
                penSettings = penSettings,
                onPenSettingsChange = {
                    penSettings = it
                    saveDrawingSettings(annotationPrefs, "pen", it)
                },
                highlighterSettings = highlighterSettings,
                onHighlighterSettingsChange = {
                    highlighterSettings = it
                    saveDrawingSettings(annotationPrefs, "highlighter", it)
                },
                fastColors = fastLaserColors,
                onFastColorsChange = {
                    fastLaserColors = it.take(8)
                    saveFastLaserColors(annotationPrefs, it)
                },
                dropperArmed = dropperArmed,
                onDropperToggle = { dropperArmed = !dropperArmed },
                onUndo = { stylusViewRef.value?.undo() },
                onRedo = { stylusViewRef.value?.redo() },
                onClear = { stylusViewRef.value?.clearAnnotations() },
                onPauseResume = {
                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                    isPlaying = exoPlayer.isPlaying
                },
                isPlaying = isPlaying,
                onScreenshot = {
                    captureAnnotationScreenshot(
                        context = context,
                        playerView = playerViewRef.value,
                        annotationView = stylusViewRef.value
                    )
                }
            )
        }
    }

    // ── Manual speed input dialog ─────────────────────────────────────────────
    if (showSpeedInputDialog) {
        AlertDialog(
            onDismissRequest = { showSpeedInputDialog = false },
            containerColor = Color(0xFF1C1C2E),
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Speed, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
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
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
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
                        val clamped = preview.coerceIn(0.1f, 8f)
                        Text(
                            "Will set: ${"%.2f".format(clamped)}×",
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
                    if (s != null) {
                        playbackSpeed = s
                        exoPlayer.playbackParameters = PlaybackParameters(s)
                    }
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

    // ── Sleep timer dialog ────────────────────────────────────────────────────
    if (showSleepDialog) {
        SleepTimerDialog(
            isActive = sleepTimerEndMs > 0,
            remainingMs = sleepTimerRemainingMs,
            onSet = { minutes ->
                sleepTimerEndMs = System.currentTimeMillis() + minutes * 60_000L
            },
            onCancel = {
                sleepTimerEndMs = 0L
                sleepTimerRemainingMs = 0L
                showSleepDialog = false
            },
            onDismiss = { showSleepDialog = false }
        )
    }
}
